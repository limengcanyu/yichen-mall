package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.audit.AuditAction;
import com.yichen.mall.framework.audit.AuditContext;
import com.yichen.mall.framework.audit.OperModules;
import com.yichen.mall.framework.notice.NoticeTemplates;
import com.yichen.mall.framework.notice.service.NoticeService;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.enums.StockLogType;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.service.StockLogService;
import com.yichen.mall.trade.dto.AfterSaleApplyRequest;
import com.yichen.mall.trade.dto.RefundApplyRequest;
import com.yichen.mall.trade.dto.RefundItemRequest;
import com.yichen.mall.trade.dto.RefundRejectRequest;
import com.yichen.mall.trade.dto.RefundReturnRequest;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderItem;
import com.yichen.mall.trade.entity.Refund;
import com.yichen.mall.trade.entity.RefundItem;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.enums.RefundStatus;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.RefundItemMapper;
import com.yichen.mall.trade.mapper.RefundMapper;
import com.yichen.mall.trade.support.AfterSaleWindow;
import com.yichen.mall.trade.support.ReturnTimeoutWindow;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * 售后服务：单品退款（仅退款 / 退货退款）与整单退款快捷入口。
 *
 * <p>四条不变量：
 * <ol>
 *   <li>金额由服务端算：整单退款取订单实付，单品退款取「成交单价 × 申请数量」，不接受前端传金额；</li>
 *   <li>额度靠条件累加占用：{@code refunded_amount + amount <= pay_amount}，拒绝/撤销时释放，
 *       并发申请不会退同一笔钱；</li>
 *   <li>状态流转一律走带 fromStatus 的条件更新，0 行即失败回滚；</li>
 *   <li>同意退款先抢状态再调渠道：渠道失败整笔回滚，售后单仍可重试。</li>
 * </ol>
 *
 * <p>订单状态只由「整单是否退完」驱动：部分退款不动订单状态，
 * 全部明细退完才从当前状态转「已退款」，避免退一件把整单卡在「退款中」。
 */
@Service
public class RefundService {

    /** 仅退款：不退货，审核通过即退款。 */
    public static final int TYPE_ONLY_REFUND = 1;
    /** 退货退款：买家寄回、商家确认收货后退款。 */
    public static final int TYPE_RETURN_REFUND = 2;

    /** 换货：只换不退，金额恒为 0 */
    public static final int TYPE_EXCHANGE = 3;

    private static final long DEFAULT_PAGE_SIZE = 10L;
    private static final int REFUND_NO_MAX_RETRY = 3;
    private static final int REFUND_NO_RANDOM_BOUND = 1000000;
    private static final String STOCK_REMARK = "退款回补库存";
    private static final String EXCHANGE_RETURN_REMARK = "换货回补库存";
    private static final String EXCHANGE_SHIP_REMARK = "换货补发扣减";
    private static final String DIFF_REFUND_NO_SUFFIX = "D";
    /** 列表筛选专用编码：只看历史自由文本单（reason_code 为空）。 */
    public static final String UNCLASSIFIED_REASON_CODE = "UNCLASSIFIED";
    private static final int SUMMARY_TOP_REASONS = 10;
    private static final int PERCENT_SCALE = 1;
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final DateTimeFormatter REFUND_NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final Random REFUND_NO_RANDOM = new Random();

    private final RefundMapper refundMapper;
    private final RefundItemMapper refundItemMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final SkuMapper skuMapper;
    private final StockLogService stockLogService;
    private final ObjectProvider<RefundGateway> refundGatewayProvider;
    private final AfterSaleWindow afterSaleWindow;
    private final RefundDiffPayService refundDiffPayService;
    private final CouponService couponService;
    private final RefundReasonService refundReasonService;
    private final PointService pointService;
    private final ReturnTimeoutWindow returnTimeoutWindow;

    private final NoticeService noticeService;

    public RefundService(RefundMapper refundMapper, RefundItemMapper refundItemMapper,
                         OrderMapper orderMapper, OrderItemMapper orderItemMapper,
                         SkuMapper skuMapper, StockLogService stockLogService,
                         ObjectProvider<RefundGateway> refundGatewayProvider,
                         AfterSaleWindow afterSaleWindow,
                         RefundDiffPayService refundDiffPayService,
                         CouponService couponService,
                         RefundReasonService refundReasonService,
                         PointService pointService,
                         ReturnTimeoutWindow returnTimeoutWindow,
                         NoticeService noticeService) {
        this.refundMapper = refundMapper;
        this.refundItemMapper = refundItemMapper;
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.skuMapper = skuMapper;
        this.stockLogService = stockLogService;
        this.refundGatewayProvider = refundGatewayProvider;
        this.afterSaleWindow = afterSaleWindow;
        this.refundDiffPayService = refundDiffPayService;
        this.couponService = couponService;
        this.refundReasonService = refundReasonService;
        this.pointService = pointService;
        this.returnTimeoutWindow = returnTimeoutWindow;
        this.noticeService = noticeService;
    }

    /**
     * 整单退款快捷入口：内部转成「全部明细 + 仅退款」，金额取订单实付。
     *
     * <p>保留该入口是为了 v0.4 的 H5 与 e2e 行为不变；新界面走 {@link #applyByItems}。
     */
    @Transactional
    public Map<String, Object> apply(Long userId, Long orderId, RefundApplyRequest request) {
        Order order = lockOrder(userId, orderId);
        List<Line> lines = new ArrayList<>();
        for (OrderItem item : itemsOf(orderId)) {
            lines.add(new Line(item, item.getQuantity()));
        }
        // 金额只算商品部分：运费不参与售后金额，整单退款时由 finishOrderIfFullyRefunded 单独退回（M29）
        BigDecimal amount = order.goodsPayable();
        return create(order, lines, TYPE_ONLY_REFUND, amount, request.getReason(), null,
                request.getDescription(), userId);
    }

    /** 买家按明细申请售后。 */
    @Transactional
    public Map<String, Object> applyByItems(Long userId, Long orderId, AfterSaleApplyRequest request) {
        Order order = lockOrder(userId, orderId);
        OrderStatus current = OrderStatus.of(order.getStatus());
        int type = request.getType() == null ? TYPE_ONLY_REFUND : request.getType();
        if (type != TYPE_ONLY_REFUND && type != TYPE_RETURN_REFUND && type != TYPE_EXCHANGE) {
            throw new BizException("售后类型不正确");
        }
        if (type != TYPE_ONLY_REFUND && current == OrderStatus.PAID) {
            throw new BizException("未发货订单只能申请仅退款");
        }

        Map<Long, OrderItem> itemById = new LinkedHashMap<>();
        for (OrderItem item : itemsOf(orderId)) {
            itemById.put(item.getId(), item);
        }
        Set<Long> seen = new LinkedHashSet<>();
        List<Line> lines = new ArrayList<>();
        BigDecimal amount = BigDecimal.ZERO;
        for (RefundItemRequest row : request.getItems()) {
            OrderItem item = itemById.get(row.getOrderItemId());
            if (item == null) {
                throw new BizException("所选商品不属于该订单，请刷新后重试");
            }
            if (!seen.add(item.getId())) {
                throw new BizException("同一商品请合并为一行申请");
            }
            int consumed = consumedQuantity(item.getId());
            int remain = item.getQuantity() - consumed;
            if (remain <= 0) {
                throw new BizException("「" + item.getSkuName() + "」已全部售后");
            }
            if (row.getQuantity() > remain) {
                throw new BizException("「" + item.getSkuName() + "」最多可售后 " + remain + " 件");
            }
            Line line = new Line(item, row.getQuantity());
            // 换规格只对换货生效：其他类型即便传了目标 SKU 也忽略，避免改坏退款语义
            if (type == TYPE_EXCHANGE && row.getExchangeSkuId() != null) {
                line = exchangeLine(item, row.getQuantity(), row.getExchangeSkuId());
            }
            lines.add(line);
            amount = amount.add(line.amount());
        }
        // 原因字典化：传了 code 就用字典当前名称落快照，不传则沿用自由文本（历史兼容）
        String[] resolved = refundReasonService.resolveForApply(type, request.getReasonCode(),
                request.getReason());
        return create(order, lines, type, amount, resolved[1], resolved[0],
                request.getDescription(), userId);
    }

    /**
     * 把「订单明细 + 目标 SKU」组装成换货明细行，并校验目标 SKU 可换。
     *
     * <p>硬性条件：同 SPU、已上架、不能是原 SKU；价格允许高低：
     * 更便宜 → 补发完成后退差价（M17）；更贵 → 买家先补款再补发（M18）。
     */
    private Line exchangeLine(OrderItem item, int quantity, Long exchangeSkuId) {
        if (exchangeSkuId.equals(item.getSkuId())) {
            throw new BizException("目标规格与原规格相同，无需选择（留空即原样换）");
        }
        Sku target = skuMapper.selectById(exchangeSkuId);
        if (target == null) {
            throw new BizException("所选换货规格不存在，请刷新后重试");
        }
        if (!item.getSpuId().equals(target.getSpuId())) {
            throw new BizException("只能换同款商品的其他规格");
        }
        if (target.getStatus() == null || target.getStatus() != 1) {
            throw new BizException("所选换货规格已下架，请换其他规格");
        }
        BigDecimal targetPrice = target.getPrice() == null ? BigDecimal.ZERO : target.getPrice();
        return new Line(item, quantity, target.getId(), target.getName(), targetPrice);
    }

    /** 买家查订单的全部售后记录（含明细），按 id 倒序。 */
    public List<Map<String, Object>> listByOrder(Long userId, Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw new BizException("订单不存在");
        }
        return refundMapper.listByOrderId(orderId).stream()
                .map(refund -> toMap(refund, true)).toList();
    }

    /** 买家查订单最近一条退款单：兼容 v0.4 的单条查询。 */
    public Map<String, Object> detailByOrder(Long userId, Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw new BizException("订单不存在");
        }
        Refund refund = refundMapper.selectLatestByOrderId(orderId);
        return refund == null ? null : toMap(refund, true);
    }

    /** 买家撤销：待审核、待买家退货可撤；待商家收货说明货已寄出，需商家处理。 */
    @Transactional
    public void cancel(Long userId, Long refundId) {
        Refund refund = requireRefund(refundId);
        if (!refund.getUserId().equals(userId)) {
            throw new BizException("退款单不存在");
        }
        RefundStatus status = RefundStatus.of(refund.getStatus());
        if (status == RefundStatus.WAIT_RECEIVE) {
            throw new BizException("退货已寄出，无法撤销，请联系商家");
        }
        if (!status.pending() && status != RefundStatus.WAIT_RETURN) {
            throw new BizException("售后单已处理，请刷新后重试");
        }
        if (refundMapper.transitCancel(refundId, status.getCode(), "user:" + userId) == 0) {
            throw new BizException("售后单状态已变更，请刷新后重试");
        }
        releaseQuota(refund);
        rollbackOrderIfRefunding(refund);
    }

    /**
     * 超时关闭待买家退货（M86）：4 待买家退货 → 9 已超时关闭。
     *
     * <p>只放行「当前确实是 4」的单；副作用只有两条——释放额度（`refunded_amount` 回落）与
     * 整单售后把订单从「退款中」退回申请前状态。**不动库存、不写 `pms_stock_log`、不退券、不返积分**：
     * 这一阶段货可能还在买家手里（只是没填单号），任何库存或资金动作都是伪造事实。
     *
     * <p>由 {@code AfterSaleCloseService} 逐单调用（跨 bean 调用，事务逐单生效），
     * 定时任务与管理端手动清理共用这一份实现。
     */
    @Transactional
    public Map<String, Object> closeTimeout(Long refundId, String reason) {
        Refund refund = requireRefund(refundId);
        if (RefundStatus.of(refund.getStatus()) != RefundStatus.WAIT_RETURN) {
            throw new BizException("当前售后单不在待退货状态");
        }
        int updated = refundMapper.transitClose(refundId, RefundStatus.WAIT_RETURN.getCode(), reason,
                LocalDateTime.now(), ReturnTimeoutWindow.SYSTEM_OPERATOR);
        if (updated == 0) {
            throw new BizException("售后单状态已变更，请刷新后重试");
        }
        releaseQuota(refund);
        rollbackOrderIfRefunding(refund);
        return toMap(requireRefund(refundId), false);
    }

    /** 买家填写退货物流：待买家退货 → 待商家收货。 */
    @Transactional
    public void returnShip(Long userId, Long refundId, RefundReturnRequest request) {
        Refund refund = requireRefund(refundId);
        if (!refund.getUserId().equals(userId)) {
            throw new BizException("退款单不存在");
        }
        if (RefundStatus.of(refund.getStatus()) != RefundStatus.WAIT_RETURN) {
            throw new BizException("当前售后单不在待退货状态");
        }
        int updated = refundMapper.transitToWaitReceive(refundId, trimToNull(request.getCompany()),
                trimToNull(request.getTrackingNo()), LocalDateTime.now());
        if (updated == 0) {
            throw new BizException("退货物流已提交或状态已变更，请刷新后重试");
        }
    }

    /** 管理端分页：可按状态、类型与订单号过滤，按 id 倒序。 */
    public PageResult<Map<String, Object>> adminPage(Integer status, Integer type, String orderNo,
                                                     long pageNo, long pageSize) {
        return adminPage(status, type, orderNo, null, pageNo, pageSize);
    }

    /**
     * 管理端售后列表（M28 加原因筛选）。{@code reasonCode} 为空表示全部；
     * 传 {@code UNCLASSIFIED} 只看历史自由文本单（{@code reason_code IS NULL}）。
     */
    public PageResult<Map<String, Object>> adminPage(Integer status, Integer type, String orderNo,
                                                     String reasonCode, long pageNo, long pageSize) {
        String code = trimToNull(reasonCode);
        boolean unclassified = UNCLASSIFIED_REASON_CODE.equalsIgnoreCase(String.valueOf(code));
        LambdaQueryWrapper<Refund> wrapper = new LambdaQueryWrapper<Refund>()
                .eq(status != null, Refund::getStatus, status)
                .eq(type != null, Refund::getRefundType, type)
                .like(orderNo != null && !orderNo.isBlank(), Refund::getOrderNo, orderNo)
                .eq(code != null && !unclassified, Refund::getReasonCode, code)
                .isNull(unclassified, Refund::getReasonCode)
                .orderByDesc(Refund::getId);
        Page<Refund> page = refundMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)),
                wrapper);
        List<Map<String, Object>> records = page.getRecords().stream()
                .map(refund -> toMap(refund, false)).toList();
        return PageResult.of(page.getTotal(), records);
    }

    /**
     * 管理端售后区间汇总（M28）：按 {@code apply_time} 左闭右开聚合，
     * 给出总量、按类型、按原因（Top 10 + 其余合并）与未分类（历史自由文本单）。
     *
     * <p>汇总永远店铺全量，不随列表筛选变化；{@code days} 只接受 1/7/30，非法回落 7。
     */
    public Map<String, Object> summary(Integer days) {
        int window = normalizeDays(days);
        LocalDate today = LocalDate.now();
        LocalDateTime start = today.minusDays(window - 1L).atStartOfDay();
        LocalDateTime end = today.plusDays(1).atStartOfDay();
        List<Refund> refunds = refundMapper.selectList(new LambdaQueryWrapper<Refund>()
                .ge(Refund::getApplyTime, start)
                .lt(Refund::getApplyTime, end));

        int totalCount = 0;
        int totalQuantity = 0;
        BigDecimal totalAmount = BigDecimal.ZERO;
        Map<Integer, ReasonAgg> byType = new LinkedHashMap<>();
        for (int type = TYPE_ONLY_REFUND; type <= TYPE_EXCHANGE; type++) {
            byType.put(type, new ReasonAgg());
        }
        Map<String, ReasonAgg> byReason = new LinkedHashMap<>();
        ReasonAgg unclassified = new ReasonAgg();
        Map<String, String> reasonNames = reasonNameByCode();
        for (Refund refund : refunds) {
            int quantity = refund.getQuantityTotal() == null ? 0 : refund.getQuantityTotal();
            BigDecimal amount = refund.getAmount() == null ? BigDecimal.ZERO : refund.getAmount();
            totalCount++;
            totalQuantity += quantity;
            totalAmount = totalAmount.add(amount);
            byType.computeIfAbsent(refundTypeOf(refund), key -> new ReasonAgg())
                    .add(quantity, amount);
            String code = trimToNull(refund.getReasonCode());
            if (code == null) {
                unclassified.add(quantity, amount);
            } else {
                // 名字优先取字典当前名称，字典项被改编码时回落到单据快照
                byReason.computeIfAbsent(code, key -> new ReasonAgg())
                        .add(quantity, amount)
                        .named(reasonNames.getOrDefault(code, refund.getReason()));
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Object> range = new LinkedHashMap<>();
        range.put("days", window);
        range.put("start", start);
        range.put("end", end);
        result.put("range", range);
        result.put("total", totals(totalCount, totalQuantity, totalAmount));

        List<Map<String, Object>> typeRows = new ArrayList<>();
        for (Map.Entry<Integer, ReasonAgg> entry : byType.entrySet()) {
            Map<String, Object> row = totals(entry.getValue().count, entry.getValue().quantity,
                    entry.getValue().amount);
            row.put("type", entry.getKey());
            row.put("label", typeLabel(entry.getKey()));
            row.put("share", percent(entry.getValue().quantity, totalQuantity));
            typeRows.add(row);
        }
        result.put("byType", typeRows);
        result.put("byReason", reasonRows(byReason, totalQuantity));
        result.put("unclassified", totals(unclassified.count, unclassified.quantity,
                unclassified.amount));
        return result;
    }

    /** 字典编码 → 名称；字典查不到的原因编码回落到单据上的名称快照。 */
    private Map<String, String> reasonNameByCode() {
        Map<String, String> names = new LinkedHashMap<>();
        for (Map<String, Object> item : refundReasonService.adminList(null, null)) {
            names.put(String.valueOf(item.get("code")), String.valueOf(item.get("name")));
        }
        return names;
    }

    private List<Map<String, Object>> reasonRows(Map<String, ReasonAgg> byReason, int totalQuantity) {
        List<Map.Entry<String, ReasonAgg>> entries = new ArrayList<>(byReason.entrySet());
        entries.sort(Comparator
                .comparingInt((Map.Entry<String, ReasonAgg> e) -> e.getValue().count).reversed()
                .thenComparing(Map.Entry::getKey));
        List<Map<String, Object>> rows = new ArrayList<>();
        ReasonAgg merged = new ReasonAgg();
        int index = 0;
        for (Map.Entry<String, ReasonAgg> entry : entries) {
            if (index++ < SUMMARY_TOP_REASONS) {
                Map<String, Object> row = totals(entry.getValue().count, entry.getValue().quantity,
                        entry.getValue().amount);
                row.put("code", entry.getKey());
                row.put("name", entry.getValue().name);
                row.put("share", percent(entry.getValue().quantity, totalQuantity));
                rows.add(row);
            } else {
                merged.merge(entry.getValue());
            }
        }
        if (merged.count > 0) {
            Map<String, Object> row = totals(merged.count, merged.quantity, merged.amount);
            row.put("code", "");
            row.put("name", "其他 " + Math.max(0, entries.size() - SUMMARY_TOP_REASONS) + " 类");
            row.put("share", percent(merged.quantity, totalQuantity));
            rows.add(row);
        }
        return rows;
    }

    private Map<String, Object> totals(int count, int quantity, BigDecimal amount) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("count", count);
        map.put("quantity", quantity);
        map.put("amount", amount == null ? BigDecimal.ZERO : amount.setScale(2, RoundingMode.HALF_UP));
        return map;
    }

    private BigDecimal percent(int part, int total) {
        if (total <= 0) {
            return BigDecimal.ZERO.setScale(PERCENT_SCALE, RoundingMode.HALF_UP);
        }
        return BigDecimal.valueOf(part)
                .multiply(HUNDRED)
                .divide(BigDecimal.valueOf(total), PERCENT_SCALE, RoundingMode.HALF_UP);
    }

    private int normalizeDays(Integer days) {
        if (days == null || (days != 1 && days != 7 && days != 30)) {
            return 7;
        }
        return days;
    }

    /** 汇总累加器：一条售后单贡献 count +1、件数与金额累加。 */
    private static final class ReasonAgg {
        private int count;
        private int quantity;
        private BigDecimal amount = BigDecimal.ZERO;
        private String name;

        private ReasonAgg add(int quantity, BigDecimal amount) {
            this.count++;
            this.quantity += quantity;
            this.amount = this.amount.add(amount);
            return this;
        }

        private ReasonAgg named(String name) {
            if (this.name == null) {
                this.name = name;
            }
            return this;
        }

        private void merge(ReasonAgg other) {
            this.count += other.count;
            this.quantity += other.quantity;
            this.amount = this.amount.add(other.amount);
        }
    }

    /** 管理端售后详情：单头 + 明细 + 退货物流。 */
    public Map<String, Object> adminDetail(Long refundId) {
        return toMap(requireRefund(refundId), true);
    }

    /**
     * 同意售后。
     *
     * <p>仅退款：抢「0 → 1」→ 调渠道 → 回写凭证 → 回补库存 → 订单判定。
     * 退货退款：只把「0 → 4 待买家退货」，不调渠道、不回补库存——货还没回来。
     */
    @Transactional
    @AuditAction(module = OperModules.REFUND, action = "refund.approve", name = "同意售后",
            targetType = "refund")
    public void approve(Long refundId, String operator) {
        Refund refund = requireInProgress(refundId);
        if (RefundStatus.of(refund.getStatus()) != RefundStatus.PENDING) {
            throw new BizException("当前售后单不可审核，请刷新后重试");
        }
        LocalDateTime now = LocalDateTime.now();
        int type = refundTypeOf(refund);
        if (type == TYPE_RETURN_REFUND || type == TYPE_EXCHANGE) {
            if (refundMapper.transitToWaitReturn(refundId, operator, now) == 0) {
                throw new BizException("售后单状态已变更，请刷新后重试");
            }
            noticeService.publish(NoticeTemplates.waitReturn(refund.getUserId(), refund.getId(),
                    refund.getRefundNo(), returnTimeoutWindow.getDays()));
            auditAgree(refund, type == TYPE_EXCHANGE ? "换货" : "退货退款，待买家退货");
            return;
        }
        if (refundMapper.transitStatus(refundId, RefundStatus.PENDING.getCode(),
                RefundStatus.REFUNDED.getCode(), null, operator, now, now, null, null) == 0) {
            throw new BizException("售后单状态已变更，请刷新后重试");
        }
        settle(refund, operator);
        noticeService.publish(NoticeTemplates.refundDone(refund.getUserId(), refund.getId(),
                refund.getRefundNo(), refund.getOrderNo(), refund.getAmount()));
        auditAgree(refund, "仅退款，已原路退回");
    }

    /** M89 审计：同意售后的摘要（件数与金额都带上，说明是退款还是进待退货）。 */
    private void auditAgree(Refund refund, String note) {
        int qty = refundQty(refund.getId());
        AuditContext.summary("同意售后「" + refund.getRefundNo() + "」，" + qty + " 件，"
                + money(refund.getAmount()) + " 元（" + note + "）");
        AuditContext.target(refund.getId(), refund.getRefundNo());
        AuditContext.detail("refundType", refundTypeOf(refund));
        AuditContext.detail("quantity", qty);
        AuditContext.detail("amount", money(refund.getAmount()));
    }

    /**
     * 管理端确认收货。
     *
     * <p>退货退款：待商家收货 → 已退款，退款 + 回补库存一并完成。
     * <p>换货：待商家收货 → 待商家补发，只回补退回商品库存，不退钱。
     */
    @Transactional
    @AuditAction(module = OperModules.REFUND, action = "refund.receive", name = "退货收货",
            targetType = "refund")
    public void receive(Long refundId, String operator) {
        Refund refund = requireRefund(refundId);
        if (RefundStatus.of(refund.getStatus()) != RefundStatus.WAIT_RECEIVE) {
            throw new BizException("当前售后单不在待收货状态");
        }
        LocalDateTime now = LocalDateTime.now();
        if (refundTypeOf(refund) == TYPE_EXCHANGE) {
            boolean collect = needsDiffCollect(refund);
            int updated = collect
                    ? refundMapper.transitToWaitDiffPay(refundId, operator, now)
                    : refundMapper.transitToWaitReship(refundId, operator, now);
            if (updated == 0) {
                throw new BizException("售后单状态已变更，请刷新后重试");
            }
            replenishExchangeReturn(refund, operator);
            return;
        }
        if (refundMapper.transitToRefundedAfterReceive(refundId, operator, now, now) == 0) {
            throw new BizException("售后单状态已变更，请刷新后重试");
        }
        settle(refund, operator);
        noticeService.publish(NoticeTemplates.refundDone(refund.getUserId(), refund.getId(),
                refund.getRefundNo(), refund.getOrderNo(), refund.getAmount()));
        int qty = refundQty(refundId);
        AuditContext.summary("售后「" + refund.getRefundNo() + "」确认收货，回补 " + qty + " 件，退款 "
                + money(refund.getAmount()) + " 元");
        AuditContext.target(refundId, refund.getRefundNo());
        AuditContext.detail("quantity", qty);
        AuditContext.detail("amount", money(refund.getAmount()));
    }

    /**
     * 管理端换货补发：待商家补发 → 换货完成。
     *
     * <p>先按明细扣减换出商品库存（条件扣减防超卖），任一 SKU 不足整单回滚；
     * 扣减成功才把状态推到完成并落补发物流，避免出现「已补发但没扣库存」。
     */
    @Transactional
    public void reship(Long refundId, RefundReturnRequest request, String operator) {
        Refund refund = requireRefund(refundId);
        if (refundTypeOf(refund) != TYPE_EXCHANGE) {
            throw new BizException("只有换货单需要补发");
        }
        if (RefundStatus.of(refund.getStatus()) != RefundStatus.WAIT_RESHIP) {
            throw new BizException("当前售后单不在待补发状态");
        }
        String company = trimToNull(request.getCompany());
        String trackingNo = trimToNull(request.getTrackingNo());
        if (company == null || trackingNo == null || trackingNo.length() < 4) {
            throw new BizException("请填写补发快递公司与运单号（运单号至少 4 位）");
        }
        for (RefundItem line : refundItemMapper.selectByRefundId(refundId)) {
            Long targetSkuId = line.getExchangeSkuId() == null
                    ? line.getSkuId() : line.getExchangeSkuId();
            String targetName = line.getExchangeSkuName() == null
                    ? line.getSkuName() : line.getExchangeSkuName();
            if (skuMapper.adjustStock(targetSkuId, -line.getQuantity()) == 0) {
                throw new BizException("库存不足，无法补发「" + targetName + "」");
            }
            stockLogService.record(targetSkuId, StockLogType.EXCHANGE_SHIP,
                    -line.getQuantity(), line.getQuantity(), refund.getOrderNo(), operator,
                    EXCHANGE_SHIP_REMARK);
        }
        if (refundMapper.transitToExchanged(refundId, company, trackingNo,
                LocalDateTime.now()) == 0) {
            throw new BizException("售后单状态已变更，请刷新后重试");
        }
        settleDiff(refund, operator);
        noticeService.publish(NoticeTemplates.exchangeReshipped(refund.getUserId(), refund.getId(),
                refund.getRefundNo(), company, trackingNo));
    }

    /**
     * 换规格退差价：补发完成后把差额原路退回。
     *
     * <p>退款单号派生 {@code {refundNo}D}，渠道按单号幂等；{@code diffRefundNo} 已存在时短路，
     * 渠道失败直接抛异常让整单事务回滚（库存扣减与状态推进一并退回），可重试。
     */
    private void settleDiff(Refund refund, String operator) {
        BigDecimal diff = refund.getDiffAmount();
        if (diff == null || diff.signum() <= 0 || refund.getDiffRefundNo() != null) {
            return;
        }
        // 补收方向的钱在「待补款 → 待补发」时已经收过，补发完成不再有资金动作
        if (refund.getDiffDirection() != null
                && refund.getDiffDirection() == RefundDiffPayService.DIRECTION_COLLECT) {
            return;
        }
        RefundGateway gateway = refundGatewayProvider.getIfAvailable();
        if (gateway == null) {
            throw new BizException("退款渠道未就绪，无法退回差价");
        }
        RefundGateway.RefundResult result = gateway.refund(refund.getOrderId(),
                refund.getRefundNo() + DIFF_REFUND_NO_SUFFIX, diff);
        refundMapper.updateDiffRefund(refund.getId(), result.refundNo(), LocalDateTime.now());
    }

    /**
     * 标记差价方向并汇总金额：更便宜 = 1 退、更贵 = 2 收。
     *
     * <p>同一张单只允许一个方向，混选（一行更贵一行更便宜）直接拒绝，
     * 否则「退多少、收多少」会互相抵消，资金与文案都说不清。
     */
    private void applyDiffDirection(Refund refund, List<Line> lines) {
        int direction = 0;
        BigDecimal total = BigDecimal.ZERO;
        for (Line line : lines) {
            BigDecimal diff = line.diff();
            if (diff.signum() == 0) {
                continue;
            }
            int current = diff.signum() > 0
                    ? RefundDiffPayService.DIRECTION_REFUND
                    : RefundDiffPayService.DIRECTION_COLLECT;
            if (direction != 0 && direction != current) {
                throw new BizException("同一售后单只能统一补收或退差价，请分开申请");
            }
            direction = current;
            total = total.add(diff.abs());
        }
        if (direction == 0) {
            return;
        }
        refund.setDiffDirection(direction);
        refund.setDiffAmount(total.setScale(2, RoundingMode.HALF_UP));
    }

    /** 是否需要在商家收货后等待买家补款。 */
    private boolean needsDiffCollect(Refund refund) {
        return refund.getDiffDirection() != null
                && refund.getDiffDirection() == RefundDiffPayService.DIRECTION_COLLECT
                && refund.getDiffAmount() != null && refund.getDiffAmount().signum() > 0;
    }

    /** 拒绝：待审核是「审核拒绝」，待商家收货是「验货不符」，都要写理由。 */
    @Transactional
    @AuditAction(module = OperModules.REFUND, action = "refund.reject", name = "拒绝售后",
            targetType = "refund")
    public void reject(Long refundId, RefundRejectRequest request, String operator) {
        Refund refund = requireInProgress(refundId);
        int from = refund.getStatus();
        if (from != RefundStatus.PENDING.getCode() && from != RefundStatus.WAIT_RECEIVE.getCode()) {
            throw new BizException("当前售后单不可拒绝，请刷新后重试");
        }
        LocalDateTime now = LocalDateTime.now();
        if (refundMapper.transitStatus(refundId, from, RefundStatus.REJECTED.getCode(),
                request.getRejectReason(), operator, now, null, null, null) == 0) {
            throw new BizException("售后单状态已变更，请刷新后重试");
        }
        releaseQuota(refund);
        rollbackOrderIfRefunding(refund);
        AuditContext.summary("拒绝售后「" + refund.getRefundNo() + "」，原因："
                + (request.getRejectReason() == null || request.getRejectReason().isBlank()
                ? "未填写" : request.getRejectReason()));
        AuditContext.target(refund.getId(), refund.getRefundNo());
        AuditContext.detail("refundType", refundTypeOf(refund));
        AuditContext.detail("quantity", refundQty(refund.getId()));
        AuditContext.detail("amount", money(refund.getAmount()));
    }

    /**
     * 创建售后单：锁订单行后由调用方传入校验过的明细与金额。
     *
     * <p>先抢额度再插单，额度失败直接抛错——并发两个请求同时通过状态检查时，
     * 只有一个能把 refunded_amount 加上去。
     */
    private Map<String, Object> create(Order order, List<Line> lines, int type, BigDecimal amount,
                                       String reason, String reasonCode, String description,
                                       Long userId) {
        OrderStatus current = OrderStatus.of(order.getStatus());
        if (current == OrderStatus.REFUNDING) {
            throw new BizException("该订单已有进行中的售后单");
        }
        if (!current.refundable()) {
            throw new BizException("当前订单状态不支持退款");
        }
        // 期限只拦新申请：已完成订单超过「确认收货 + N 天」直接拒绝，已提交的售后单不受影响
        afterSaleWindow.check(order);
        if (refundMapper.selectInProgressByOrderId(order.getId()) != null) {
            throw new BizException("该订单已有进行中的售后单，请先处理");
        }
        if (type == TYPE_EXCHANGE) {
            // 换货不动钱：忽略前端金额，也不占退款额度
            amount = BigDecimal.ZERO;
        } else {
            if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
                throw new BizException("退款金额不正确，请刷新后重试");
            }
            // 额度只看商品额（实付 − 运费），运费在 oms_order 里由 refunded_freight 单独记（M29）
            BigDecimal goodsPayable = order.goodsPayable();
            BigDecimal refunded = order.getRefundedAmount() == null
                    ? BigDecimal.ZERO : order.getRefundedAmount();
            BigDecimal remain = goodsPayable.subtract(refunded);
            if (remain.compareTo(BigDecimal.ZERO) <= 0) {
                throw new BizException("超出可退金额，请刷新后重试");
            }
            if (amount.compareTo(remain) > 0) {
                // 满减/券/积分抵扣是整单优惠，不摊到明细单价里：覆盖剩余全部件数时由这笔退款吸收差额，
                // 否则用户永远退不掉一张带优惠的订单；只退一部分时仍按单价×件数校验，超额继续拒绝
                if (!coversWholeOrder(order, lines)) {
                    throw new BizException("超出可退金额，请刷新后重试");
                }
                amount = remain;
            }
            if (orderMapper.reserveRefundAmount(order.getId(), amount) == 0) {
                throw new BizException("超出可退金额，请刷新后重试");
            }
        }

        int totalQuantity = 0;
        for (Line line : lines) {
            totalQuantity += line.quantity();
        }
        Refund refund = new Refund();
        refund.setTenantId(TenantContext.getTenantId());
        refund.setOrderId(order.getId());
        refund.setOrderNo(order.getOrderNo());
        refund.setUserId(userId);
        refund.setRefundType(type);
        refund.setItemCount(lines.size());
        refund.setQuantityTotal(totalQuantity);
        refund.setAmount(amount);
        if (type == TYPE_EXCHANGE) {
            applyDiffDirection(refund, lines);
        }
        refund.setReason(reason);
        refund.setReasonCode(reasonCode);
        refund.setDescription(trimToNull(description));
        refund.setStatus(RefundStatus.PENDING.getCode());
        refund.setOrderStatusBefore(current.getCode());
        refund.setApplyTime(LocalDateTime.now());
        insertRefund(refund);
        for (Line line : lines) {
            insertItem(refund.getId(), line);
        }

        // 换货不改订单状态：订单继续停在已发货/已完成，只有退款才进「退款中」
        if (type != TYPE_EXCHANGE && coversWholeOrder(order, lines)) {
            int updated = orderMapper.transitStatus(order.getId(), current.getCode(),
                    OrderStatus.REFUNDING.getCode(), null, null);
            if (updated == 0) {
                throw new BizException("订单状态已变更，请刷新后重试");
            }
        }
        return toMap(refund, true);
    }

    /** 本次申请是否覆盖订单剩余的全部数量（决定订单是否进「退款中」）。 */
    private boolean coversWholeOrder(Order order, List<Line> lines) {
        List<OrderItem> orderItems = itemsOf(order.getId());
        if (orderItems.isEmpty()) {
            return true;
        }
        int remainTotal = 0;
        for (OrderItem item : orderItems) {
            remainTotal += item.getQuantity() - consumedQuantity(item.getId());
        }
        int requested = 0;
        for (Line line : lines) {
            requested += line.quantity();
        }
        return remainTotal > 0 && requested >= remainTotal;
    }

    /** 退款执行：调渠道 → 回写凭证 → 回补库存 → 订单判定。调用方必须先抢到状态。 */
    private void settle(Refund refund, String operator) {
        RefundGateway gateway = refundGatewayProvider.getIfAvailable();
        if (gateway == null) {
            throw new BizException("退款渠道未就绪");
        }
        RefundGateway.RefundResult result = gateway.refund(refund.getOrderId(),
                refund.getRefundNo(), refund.getAmount());
        refundMapper.updateChannelInfo(refund.getId(), result.channel(), result.refundNo());
        replenish(refund, operator);
        finishOrderIfFullyRefunded(refund.getOrderId());
    }

    /**
     * 回补可用库存：按退款明细的数量加，只加 stock 不碰 locked_stock。
     *
     * <p>v0.4 的存量退款单没有明细行，回退为「整单全部明细全量回补」，保证老单据可重试。
     */
    private void replenish(Refund refund, String operator) {
        List<RefundItem> lines = refundItemMapper.selectByRefundId(refund.getId());
        if (lines.isEmpty()) {
            for (OrderItem item : itemsOf(refund.getOrderId())) {
                replenishOne(item.getSkuId(), item.getQuantity(), refund.getOrderNo(), operator);
            }
            return;
        }
        for (RefundItem line : lines) {
            replenishOne(line.getSkuId(), line.getQuantity(), refund.getOrderNo(), operator);
        }
    }

    private void replenishOne(Long skuId, int quantity, String orderNo, String operator) {
        if (skuMapper.adjustStock(skuId, quantity) > 0) {
            stockLogService.record(skuId, StockLogType.REFUND, quantity, 0, orderNo, operator,
                    STOCK_REMARK);
        }
    }

    /** 换货回补：商家收到退回商品，按明细加回可用库存，流水类型与退款回补区分。 */
    private void replenishExchangeReturn(Refund refund, String operator) {
        for (RefundItem line : refundItemMapper.selectByRefundId(refund.getId())) {
            if (skuMapper.adjustStock(line.getSkuId(), line.getQuantity()) > 0) {
                stockLogService.record(line.getSkuId(), StockLogType.EXCHANGE_RETURN,
                        line.getQuantity(), 0, refund.getOrderNo(), operator,
                        EXCHANGE_RETURN_REMARK);
            }
        }
    }

    /** 全部明细都退完时把订单推到「已退款」；部分退款不动订单状态。 */
    private void finishOrderIfFullyRefunded(Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null) {
            return;
        }
        // 商品部分退完才算整单退款：pay_amount 里含运费，直接比会把运费当成商品额（M29）
        BigDecimal goodsPayable = order.goodsPayable();
        BigDecimal refunded = order.getRefundedAmount() == null
                ? BigDecimal.ZERO : order.getRefundedAmount();
        if (refunded.compareTo(goodsPayable) < 0) {
            return;
        }
        OrderStatus current = OrderStatus.of(order.getStatus());
        if (current == OrderStatus.REFUNDED) {
            return;
        }
        current.checkTransitTo(OrderStatus.REFUNDED);
        if (orderMapper.transitStatus(orderId, current.getCode(),
                OrderStatus.REFUNDED.getCode(), null, null) == 0) {
            throw new BizException("订单状态已变更，请刷新后重试");
        }
        // 运费随整单退款一并退回：refunded_freight = 0 条件更新保证只写一次，且不算进退款额度（M29）
        orderMapper.markRefundedFreight(orderId);
        // 整单退完才退券：部分退款订单仍可继续用券，换货不涉及券
        couponService.releaseByOrder(orderId);
        // 整单退款回退积分（M32）：退回本单抵扣的、扣回本单获得的，部分退款与换货不动
        pointService.onFullRefund(order);
    }

    private void releaseQuota(Refund refund) {
        orderMapper.releaseRefundAmount(refund.getOrderId(), refund.getAmount());
    }

    /** 只有整单售后会占用订单的「退款中」状态；部分售后不动订单，这里自然跳过。 */
    private void rollbackOrderIfRefunding(Refund refund) {
        Order order = orderMapper.selectById(refund.getOrderId());
        if (order == null || OrderStatus.of(order.getStatus()) != OrderStatus.REFUNDING) {
            return;
        }
        OrderStatus before = OrderStatus.of(refund.getOrderStatusBefore());
        if (orderMapper.transitStatus(refund.getOrderId(), OrderStatus.REFUNDING.getCode(),
                before.getCode(), null, null) == 0) {
            throw new BizException("订单状态已变更，请刷新后重试");
        }
    }

    private Order lockOrder(Long userId, Long orderId) {
        Order order = orderMapper.selectByIdForUpdate(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw new BizException("订单不存在");
        }
        return order;
    }

    /** 售后单总件数（明细数量求和，审计摘要用）。 */
    private int refundQty(Long refundId) {
        int total = 0;
        for (RefundItem line : refundItemMapper.selectByRefundId(refundId)) {
            total += line.getQuantity() == null ? 0 : line.getQuantity();
        }
        return total;
    }

    /** 金额展示：空按 0.00 写（售后金额不为空，这里只做防御）。 */
    private static String money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private List<OrderItem> itemsOf(Long orderId) {
        return orderItemMapper.selectList(new LambdaQueryWrapper<OrderItem>()
                .eq(OrderItem::getOrderId, orderId));
    }

    private Refund requireRefund(Long refundId) {
        Refund refund = refundMapper.selectById(refundId);
        if (refund == null) {
            throw new BizException("退款单不存在");
        }
        return refund;
    }

    /**
     * 批量只读：按 id 取售后单，返回 id → 单（不存在的 id 不出现在结果里）。
     *
     * <p>只读、无副作用，供批量层做状态预检与回填结果状态；租户与逻辑删除条件由插件自动追加。
     * 批量层不直接注入 {@code RefundMapper}，所有售后读取都从这里走。
     */
    public Map<Long, Refund> loadByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, Refund> map = new LinkedHashMap<>();
        for (Refund refund : refundMapper.selectBatchIds(ids)) {
            map.put(refund.getId(), refund);
        }
        return map;
    }

    private Refund requireInProgress(Long refundId) {
        Refund refund = requireRefund(refundId);
        if (!RefundStatus.of(refund.getStatus()).inProgress()) {
            throw new BizException("售后单已处理，请刷新后重试");
        }
        return refund;
    }

    /** 已占用售后名额的件数：已退款 + 换货完成；进行中的售后单本身会阻断新申请。 */
    private int consumedQuantity(Long orderItemId) {
        return refundItemMapper.sumRefundedQuantity(orderItemId)
                + refundItemMapper.sumExchangedQuantity(orderItemId);
    }

    private int refundTypeOf(Refund refund) {
        return refund.getRefundType() == null ? TYPE_ONLY_REFUND : refund.getRefundType();
    }

    /** 插入退款单，单号碰撞时换号重试（与订单号同款处理）。 */
    private void insertRefund(Refund refund) {
        for (int attempt = 1; attempt <= REFUND_NO_MAX_RETRY; attempt++) {
            refund.setRefundNo("RF" + LocalDateTime.now().format(REFUND_NO_FMT)
                    + String.format("%06d", REFUND_NO_RANDOM.nextInt(REFUND_NO_RANDOM_BOUND)));
            try {
                refundMapper.insert(refund);
                return;
            } catch (DuplicateKeyException e) {
                if (attempt == REFUND_NO_MAX_RETRY) {
                    throw new BizException("退款申请提交失败，请稍后重试");
                }
                refund.setId(null);
            }
        }
    }

    private void insertItem(Long refundId, Line line) {
        RefundItem item = new RefundItem();
        item.setTenantId(TenantContext.getTenantId());
        item.setRefundId(refundId);
        item.setOrderItemId(line.item().getId());
        item.setSkuId(line.item().getSkuId());
        item.setSpuId(line.item().getSpuId());
        item.setSkuName(line.item().getSkuName());
        item.setSkuPrice(line.item().getSkuPrice());
        item.setQuantity(line.quantity());
        item.setAmount(line.amount());
        item.setExchangeSkuId(line.exchangeSkuId());
        item.setExchangeSkuName(line.exchangeSkuName());
        item.setExchangeSkuPrice(line.exchangeSkuPrice());
        refundItemMapper.insert(item);
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private Map<String, Object> toMap(Refund refund, boolean withItems) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", refund.getId());
        map.put("refundNo", refund.getRefundNo());
        map.put("orderId", refund.getOrderId());
        map.put("orderNo", refund.getOrderNo());
        map.put("userId", refund.getUserId());
        int type = refundTypeOf(refund);
        map.put("type", type);
        map.put("typeLabel", typeLabel(type));
        map.put("amount", refund.getAmount());
        map.put("itemCount", refund.getItemCount() == null ? 0 : refund.getItemCount());
        map.put("quantityTotal", refund.getQuantityTotal() == null ? 0 : refund.getQuantityTotal());
        map.put("reason", refund.getReason());
        map.put("reasonCode", refund.getReasonCode());
        map.put("description", refund.getDescription());
        map.put("status", refund.getStatus());
        map.put("statusLabel", RefundStatus.of(refund.getStatus()).getLabel());
        map.put("orderStatusBefore", refund.getOrderStatusBefore());
        map.put("rejectReason", refund.getRejectReason());
        map.put("closeReason", refund.getCloseReason());
        map.put("closeTime", refund.getCloseTime());
        map.put("channel", refund.getChannel());
        map.put("channelRefundNo", refund.getChannelRefundNo());
        map.put("returnCompany", refund.getReturnCompany());
        map.put("returnTrackingNo", refund.getReturnTrackingNo());
        map.put("returnTime", refund.getReturnTime());
        map.put("receiveTime", refund.getReceiveTime());
        map.put("receiveOperator", refund.getReceiveOperator());
        map.put("reshipCompany", refund.getReshipCompany());
        map.put("reshipTrackingNo", refund.getReshipTrackingNo());
        map.put("reshipTime", refund.getReshipTime());
        map.put("diffAmount", refund.getDiffAmount());
        map.put("diffDirection", refund.getDiffDirection());
        map.put("diffRefundNo", refund.getDiffRefundNo());
        map.put("diffRefundTime", refund.getDiffRefundTime());
        map.put("diffPayTime", refund.getDiffPayTime());
        if (type == TYPE_EXCHANGE && needsDiffCollect(refund)
                && RefundStatus.of(refund.getStatus()) == RefundStatus.WAIT_DIFF_PAY) {
            map.put("diffPayDeadline", refundDiffPayService.deadline(refund));
        }
        map.put("applyTime", refund.getApplyTime());
        map.put("auditTime", refund.getAuditTime());
        map.put("refundTime", refund.getRefundTime());
        map.put("operator", refund.getOperator());
        if (type == TYPE_EXCHANGE) {
            map.put("exchangeSummary", exchangeSummary(refund.getId()));
        }
        if (withItems) {
            if (type == TYPE_EXCHANGE) {
                map.put("diffPay", refundDiffPayService.describe(refund));
            }
            map.put("items", itemMaps(refund.getId()));
        }
        return map;
    }

    /** 售后类型文案（唯一实现：买家/管理端/超时清理编排层都从这里取）。 */
    public String typeLabel(int type) {
        if (type == TYPE_RETURN_REFUND) {
            return "退货退款";
        }
        return type == TYPE_EXCHANGE ? "换货" : "仅退款";
    }

    private List<Map<String, Object>> itemMaps(Long refundId) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (RefundItem item : refundItemMapper.selectByRefundId(refundId)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("orderItemId", item.getOrderItemId());
            row.put("skuId", item.getSkuId());
            row.put("skuName", item.getSkuName());
            row.put("skuPrice", item.getSkuPrice());
            row.put("quantity", item.getQuantity());
            row.put("amount", item.getAmount());
            row.put("exchangeSkuId", item.getExchangeSkuId());
            row.put("exchangeSkuName", item.getExchangeSkuName());
            row.put("exchangeSkuPrice", item.getExchangeSkuPrice());
            items.add(row);
        }
        return items;
    }

    /**
     * 换规格摘要：「500g 装 → 1kg 装」，多行用「、」连接；全部原样换时返回 null。
     *
     * <p>管理端列表拿不到明细，用一行文案让商家一眼看出要发什么规格。
     */
    private String exchangeSummary(Long refundId) {
        Set<String> parts = new LinkedHashSet<>();
        for (RefundItem item : refundItemMapper.selectByRefundId(refundId)) {
            if (item.getExchangeSkuName() != null) {
                parts.add(item.getSkuName() + " → " + item.getExchangeSkuName());
            }
        }
        return parts.isEmpty() ? null : String.join("、", parts);
    }

    /** 一行售后明细：订单明细 + 本次退款数量。 */
    private record Line(OrderItem item, int quantity, Long exchangeSkuId, String exchangeSkuName,
                        BigDecimal exchangeSkuPrice) {

        Line(OrderItem item, int quantity) {
            this(item, quantity, null, null, null);
        }

        BigDecimal amount() {
            BigDecimal price = item.getSkuPrice() == null ? BigDecimal.ZERO : item.getSkuPrice();
            return price.multiply(BigDecimal.valueOf(quantity));
        }

        /** 换规格退差价：成交单价 − 目标现价，乘件数；原样换（无目标价）为 0。 */
        BigDecimal diff() {
            if (exchangeSkuPrice == null) {
                return BigDecimal.ZERO;
            }
            BigDecimal price = item.getSkuPrice() == null ? BigDecimal.ZERO : item.getSkuPrice();
            return price.subtract(exchangeSkuPrice).multiply(BigDecimal.valueOf(quantity));
        }
    }
}
