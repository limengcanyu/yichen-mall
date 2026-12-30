package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.trade.dto.OrderInvoiceRequests;
import com.yichen.mall.trade.dto.OrderInvoiceViews;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderInvoice;
import com.yichen.mall.trade.entity.OrderInvoiceRed;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.mapper.OrderInvoiceMapper;
import com.yichen.mall.trade.mapper.OrderInvoiceQueryMapper;
import com.yichen.mall.trade.mapper.OrderInvoiceRedMapper;
import com.yichen.mall.trade.mapper.OrderInvoiceRedRow;
import com.yichen.mall.trade.mapper.OrderInvoiceSummaryRow;
import com.yichen.mall.trade.mapper.OrderMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 订单开票（M78，销项发票）的唯一实现。
 *
 * <p>口径：
 * <ul>
 *   <li><b>可开票金额 = 实付净额</b> {@code pay_amount − refunded_amount − refunded_freight}：
 *       发票按消费者实际支付的总额（价税合计）开，含运费；与售后额度 {@code goodsPayable} 不是一个口径。</li>
 *   <li><b>一张订单同时最多一张有效申请</b>（{@code status} 0/1），驳回与撤销后可重新申请；
 *       不建唯一键，唯一性由本类现查（同 M45 售后单的取舍）。</li>
 *   <li><b>发票是另一个维度</b>：不动订单状态、不动库存、不写 {@code pms_stock_log}、不碰积分与券；
 *       已开票的申请不因后续退款回滚（红冲不在本期）。</li>
 *   <li><b>开票金额变了就拒绝开票</b>而不是悄悄改金额：让买家撤销后按现在的净额重新申请。</li>
 * </ul>
 */
@Service
public class OrderInvoiceService {

    private static final long DEFAULT_PAGE_SIZE = 20L;
    private static final int MAX_TITLE = 64;
    private static final int MAX_EMAIL = 128;
    private static final int MAX_REMARK = 200;
    private static final int MAX_REJECT_REASON = 100;
    private static final int MAX_INVOICE_NO = 64;
    private static final int MAX_INVOICE_URL = 512;
    private static final int MAX_KEYWORD = 32;
    private static final long EXPORT_LIMIT = 5000L;
    private static final int AMOUNT_SCALE = 2;

    /** 税号：15~20 位大写字母或数字（统一转大写后校验）。 */
    private static final Pattern TAX_NO = Pattern.compile("^[A-Z0-9]{15,20}$");
    /** 邮箱：宽松格式校验（不发信，只挡明显错误）。 */
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("uuuu-MM-dd")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private final OrderMapper orderMapper;
    private final OrderInvoiceMapper invoiceMapper;
    private final OrderInvoiceRedMapper redMapper;
    private final OrderInvoiceQueryMapper queryMapper;
    private final CsvCodec csvCodec;

    public OrderInvoiceService(OrderMapper orderMapper, OrderInvoiceMapper invoiceMapper,
                               OrderInvoiceRedMapper redMapper, OrderInvoiceQueryMapper queryMapper,
                               CsvCodec csvCodec) {
        this.orderMapper = orderMapper;
        this.invoiceMapper = invoiceMapper;
        this.redMapper = redMapper;
        this.queryMapper = queryMapper;
        this.csvCodec = csvCodec;
    }

    // ------------------------------------------------------------------ 买家侧

    /** 申请开票：金额由服务端按当前实付净额重算并快照，前端不传金额。 */
    @Transactional
    public OrderInvoiceViews.View apply(Long userId, Long orderId, OrderInvoiceRequests.Apply request) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || !Objects.equals(order.getUserId(), userId)) {
            throw new BizException("订单不存在");
        }
        requirePayableStatus(order);
        BigDecimal payable = payableOf(order);
        if (payable.compareTo(ZERO) <= 0) {
            throw new BizException("该订单可开票金额为 0，无法申请开票");
        }
        Normalized normalized = normalize(request);
        Long active = invoiceMapper.selectCount(new LambdaQueryWrapper<OrderInvoice>()
                .eq(OrderInvoice::getOrderId, orderId)
                .in(OrderInvoice::getStatus, OrderInvoice.STATUS_PENDING, OrderInvoice.STATUS_ISSUED));
        if (active != null && active > 0) {
            throw new BizException("该订单已有一张待开票或已开票的申请，请勿重复提交");
        }
        OrderInvoice invoice = new OrderInvoice();
        invoice.setOrderId(order.getId());
        invoice.setOrderNo(order.getOrderNo());
        invoice.setUserId(order.getUserId());
        invoice.setTitleType(normalized.titleType());
        invoice.setTitle(normalized.title());
        invoice.setTaxNo(normalized.taxNo());
        invoice.setEmail(normalized.email());
        invoice.setInvoiceType(normalized.invoiceType());
        invoice.setAmount(payable);
        invoice.setStatus(OrderInvoice.STATUS_PENDING);
        invoice.setRemark(trimToNull(request.remark()));
        invoice.setCreatedAt(LocalDateTime.now());
        invoice.setUpdatedAt(invoice.getCreatedAt());
        invoiceMapper.insert(invoice);
        return OrderInvoiceViews.View.of(invoice, refundedTotalOf(order), ZERO);
    }

    /** 订单当前有效申请（0 待开票 / 1 已开票），没有返回 {@code null}。 */
    public OrderInvoiceViews.View current(Long userId, Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || !Objects.equals(order.getUserId(), userId)) {
            throw new BizException("订单不存在");
        }
        OrderInvoice invoice = invoiceMapper.selectOne(new LambdaQueryWrapper<OrderInvoice>()
                .eq(OrderInvoice::getOrderId, orderId)
                .in(OrderInvoice::getStatus, OrderInvoice.STATUS_PENDING, OrderInvoice.STATUS_ISSUED)
                .orderByDesc(OrderInvoice::getId)
                .last("LIMIT 1"));
        return invoice == null ? null : OrderInvoiceViews.View.of(invoice, refundedTotalOf(order),
                redTotalOf(invoice.getId()));
    }

    /** 我的开票记录：按 id 倒序，可按状态过滤（含已驳回 / 已撤销）。 */
    public PageResult<OrderInvoiceViews.View> pageMine(Long userId, Integer status, long pageNo, long pageSize) {
        Integer st = normalizeStatus(status);
        LambdaQueryWrapper<OrderInvoice> wrapper = new LambdaQueryWrapper<OrderInvoice>()
                .eq(OrderInvoice::getUserId, userId)
                .eq(st != null, OrderInvoice::getStatus, st)
                .orderByDesc(OrderInvoice::getId);
        Page<OrderInvoice> page = invoiceMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)), wrapper);
        return PageResult.of(page.getTotal(), decorate(page.getRecords()));
    }

    /** 买家撤销：仅待开票可撤。 */
    @Transactional
    public OrderInvoiceViews.View cancel(Long userId, Long invoiceId) {
        OrderInvoice invoice = requireOwned(userId, invoiceId);
        if (invoice.getStatus() != OrderInvoice.STATUS_PENDING) {
            throw new BizException("只有待开票的申请可以撤销");
        }
        LocalDateTime now = LocalDateTime.now();
        int updated = invoiceMapper.update(null, new LambdaUpdateWrapper<OrderInvoice>()
                .eq(OrderInvoice::getId, invoiceId)
                .eq(OrderInvoice::getStatus, OrderInvoice.STATUS_PENDING)
                .set(OrderInvoice::getStatus, OrderInvoice.STATUS_CANCELED)
                .set(OrderInvoice::getCanceledAt, now)
                .set(OrderInvoice::getUpdatedAt, now));
        if (updated == 0) {
            throw new BizException("申请状态已变化，请刷新后重试");
        }
        return decorated(invoiceMapper.selectById(invoiceId));
    }

    // ------------------------------------------------------------------ 管理端

    /** 管理端台账：单表查询，订单号与金额都是快照，不 join 订单。 */
    public PageResult<OrderInvoiceViews.View> adminPage(Integer status, String keyword, String from, String to,
                                                        long pageNo, long pageSize) {
        LambdaQueryWrapper<OrderInvoice> wrapper = adminWrapper(status, keyword, from, to);
        Page<OrderInvoice> page = invoiceMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)), wrapper);
        return PageResult.of(page.getTotal(), decorate(page.getRecords()));
    }

    /** KPI：待开票看全量（旧的也得处理），已开票 / 已驳回只算 {@code [from, to)}。 */
    public OrderInvoiceViews.Summary summary(String from, String to) {
        Range range = parseRange(from, to);
        // 不带日期时默认「本月 1 日 ~ 今天」：区间聚合用 `created_at >= NULL` 会恒假，
        // 已开票 / 已驳回会永远显示 0（M78 真机验收时发现的缺陷）。
        if (range.fromTime() == null && range.toTimeExclusive() == null) {
            LocalDate today = LocalDate.now();
            range = new Range(today.withDayOfMonth(1).atStartOfDay(), today.plusDays(1).atStartOfDay());
        }
        OrderInvoiceSummaryRow row = queryMapper.summary(range.fromTime(), range.toTimeExclusive());
        // 红冲额按「红冲日期」归集（票面按申请时间），两个时钟不同源，所以单独一次查询
        LocalDate redFrom = parseDate(from);
        LocalDate redTo = parseDate(to);
        BigDecimal redAmount = queryMapper.sumRedAmount(redFrom, redTo == null ? null : redTo.plusDays(1));
        return new OrderInvoiceViews.Summary(row.pendingCount(), money(row.pendingAmount()), row.issuedCount(),
                money(row.issuedAmount()), row.rejectedCount(), queryMapper.countPendingRed(), money(redAmount));
    }

    /** 管理端详情：申请 + 订单摘要 + **此刻**可开票额（与快照不一致时前端要提示）。 */
    public OrderInvoiceViews.Detail detail(Long invoiceId) {
        OrderInvoice invoice = requireInvoice(invoiceId);
        Order order = orderMapper.selectById(invoice.getOrderId());
        if (order == null) {
            throw new BizException("订单不存在");
        }
        OrderStatus status = OrderStatus.of(order.getStatus() == null ? 0 : order.getStatus());
        BigDecimal refundedTotal = refundedTotalOf(order);
        return new OrderInvoiceViews.Detail(
                OrderInvoiceViews.View.of(invoice, refundedTotal, redTotalOf(invoice.getId())),
                money(order.getPayAmount()), money(order.getRefundedAmount()), money(order.getRefundedFreight()),
                refundedTotal, payableOf(order), status.getCode(), status.getLabel(), redsOf(invoice.getId()));
    }

    /** 管理端开票：重算净额并比对快照，金额变了就拒绝（不悄悄改发票金额）。 */
    @Transactional
    public OrderInvoiceViews.View issue(Long invoiceId, OrderInvoiceRequests.Issue request, String operator) {
        OrderInvoice invoice = requireInvoice(invoiceId);
        if (invoice.getStatus() != OrderInvoice.STATUS_PENDING) {
            throw new BizException("申请状态已变化，请刷新后重试");
        }
        Order order = orderMapper.selectById(invoice.getOrderId());
        if (order == null) {
            throw new BizException("订单不存在");
        }
        int orderStatus = order.getStatus() == null ? 0 : order.getStatus();
        if (orderStatus == OrderStatus.REFUNDING.getCode() || orderStatus == OrderStatus.REFUNDED.getCode()) {
            throw new BizException("该订单在退款中或已退款，无法开票");
        }
        BigDecimal payable = payableOf(order);
        if (payable.compareTo(invoice.getAmount()) != 0) {
            throw new BizException("该订单已发生退款，可开票金额已变为 " + moneyText(payable)
                    + " 元，请让买家撤销后重新申请");
        }
        String invoiceNo = requireInvoiceNo(request.invoiceNo());
        int invoiceType = resolveInvoiceType(invoice.getInvoiceType(), request.invoiceType());
        LocalDate issuedAt = parseIssuedAt(request.issuedAt());
        String url = normalizeUrl(request.invoiceUrl());
        LocalDateTime now = LocalDateTime.now();
        int updated = invoiceMapper.update(null, new LambdaUpdateWrapper<OrderInvoice>()
                .eq(OrderInvoice::getId, invoiceId)
                .eq(OrderInvoice::getStatus, OrderInvoice.STATUS_PENDING)
                .set(OrderInvoice::getStatus, OrderInvoice.STATUS_ISSUED)
                .set(OrderInvoice::getInvoiceNo, invoiceNo)
                .set(OrderInvoice::getInvoiceType, invoiceType)
                .set(OrderInvoice::getInvoiceUrl, url)
                .set(OrderInvoice::getIssuedAt, issuedAt)
                .set(OrderInvoice::getIssuedBy, operator)
                .set(OrderInvoice::getUpdatedAt, now));
        if (updated == 0) {
            throw new BizException("申请状态已变化，请刷新后重试");
        }
        return decorated(invoiceMapper.selectById(invoiceId));
    }

    /** 管理端驳回：原因 2~100 字，驳回后买家可重新申请。 */
    @Transactional
    public OrderInvoiceViews.View reject(Long invoiceId, OrderInvoiceRequests.Reject request, String operator) {
        OrderInvoice invoice = requireInvoice(invoiceId);
        if (invoice.getStatus() != OrderInvoice.STATUS_PENDING) {
            throw new BizException("申请状态已变化，请刷新后重试");
        }
        String reason = request.reason() == null ? "" : request.reason().trim();
        if (reason.isEmpty()) {
            throw new BizException("请填写驳回原因");
        }
        if (reason.length() > MAX_REJECT_REASON) {
            throw new BizException("驳回原因最多 " + MAX_REJECT_REASON + " 字");
        }
        LocalDateTime now = LocalDateTime.now();
        int updated = invoiceMapper.update(null, new LambdaUpdateWrapper<OrderInvoice>()
                .eq(OrderInvoice::getId, invoiceId)
                .eq(OrderInvoice::getStatus, OrderInvoice.STATUS_PENDING)
                .set(OrderInvoice::getStatus, OrderInvoice.STATUS_REJECTED)
                .set(OrderInvoice::getRejectReason, reason)
                .set(OrderInvoice::getRejectedAt, now)
                .set(OrderInvoice::getRejectedBy, operator)
                .set(OrderInvoice::getUpdatedAt, now));
        if (updated == 0) {
            throw new BizException("申请状态已变化，请刷新后重试");
        }
        return decorated(invoiceMapper.selectById(invoiceId));
    }

    /** 导出：12 列 CSV（UTF-8 BOM），>5000 行直接拒绝不截断。 */
    public byte[] export(Integer status, String keyword, String from, String to) {
        LambdaQueryWrapper<OrderInvoice> wrapper = adminWrapper(status, keyword, from, to);
        Long total = invoiceMapper.selectCount(wrapper);
        if (total != null && total > EXPORT_LIMIT) {
            throw new BizException("导出最多 " + EXPORT_LIMIT + " 行，请缩小筛选范围");
        }
        List<OrderInvoiceViews.View> records = decorate(invoiceMapper.selectList(wrapper));
        List<List<String>> rows = new ArrayList<>();
        // 12 → 14 列（M81）：票面后面紧跟「已红冲 / 剩余可红冲」，导出的合计不再是虚高的票面
        rows.add(List.of("orderNo", "statusLabel", "titleTypeLabel", "title", "taxNo", "email", "invoiceTypeLabel",
                "amount", "redAmount", "redRemain", "invoiceNo", "issuedAt", "createdAt", "rejectReason"));
        for (OrderInvoiceViews.View invoice : records) {
            List<String> line = new ArrayList<>();
            line.add(nullToEmpty(invoice.orderNo()));
            line.add(invoice.statusLabel());
            line.add(invoice.titleTypeLabel());
            line.add(nullToEmpty(invoice.title()));
            line.add(nullToEmpty(invoice.taxNo()));
            line.add(nullToEmpty(invoice.email()));
            line.add(invoice.invoiceTypeLabel());
            line.add(invoice.amount() == null ? "" : moneyText(invoice.amount()));
            line.add(moneyText(invoice.redAmount()));
            line.add(moneyText(invoice.redRemain()));
            line.add(nullToEmpty(invoice.invoiceNo()));
            line.add(invoice.issuedAt() == null ? "" : invoice.issuedAt().format(DATE_FMT));
            line.add(invoice.createdAt() == null ? "" : invoice.createdAt().format(DateTimeFormatter
                    .ofPattern("yyyy-MM-dd HH:mm:ss")));
            line.add(nullToEmpty(invoice.rejectReason()));
            rows.add(line);
        }
        return (CsvCodec.BOM + csvCodec.build(rows)).getBytes(StandardCharsets.UTF_8);
    }

    /**
     * 登记红冲（M81）：把退款对应的票面冲掉，票面与票状态都不改。
     *
     * <p>可红冲额度 = {@code max(min(票面, 退款合计) − 已红冲, 0)}；只允许「已开票」且订单已发生退款。
     * 锁一张票的行（{@code SELECT ... FOR UPDATE}）防止两个管理员同时按同一个余额各冲一次，
     * 让第二次拿到的是已经扣减后的余额。
     */
    @Transactional
    public OrderInvoiceViews.RedResult red(Long invoiceId, OrderInvoiceRequests.Red request, String operator) {
        OrderInvoice invoice = invoiceMapper.selectForUpdate(invoiceId);
        if (invoice == null) {
            throw new BizException("申请不存在，请刷新后重试");
        }
        if (invoice.getStatus() == null || invoice.getStatus() != OrderInvoice.STATUS_ISSUED) {
            throw new BizException("只有已开票的发票可以登记红冲");
        }
        Order order = orderMapper.selectById(invoice.getOrderId());
        if (order == null) {
            throw new BizException("订单不存在");
        }
        BigDecimal refunded = refundedTotalOf(order);
        if (refunded.compareTo(ZERO) <= 0) {
            throw new BizException("该订单尚未发生退款，无需红冲");
        }
        BigDecimal redTotal = redTotalOf(invoiceId);
        BigDecimal cap = OrderInvoiceViews.redCapOf(invoice.getAmount(), refunded, redTotal);
        if (cap.compareTo(ZERO) <= 0) {
            throw new BizException("该发票已按退款金额全部红冲，无剩余可红冲额度");
        }
        BigDecimal amount = request.amount() == null ? ZERO : request.amount();
        if (amount.stripTrailingZeros().scale() > AMOUNT_SCALE) {
            throw new BizException("红冲金额最多 " + AMOUNT_SCALE + " 位小数");
        }
        amount = amount.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
        if (amount.compareTo(ZERO) <= 0) {
            throw new BizException("红冲金额必须大于 0");
        }
        if (amount.compareTo(cap) > 0) {
            throw new BizException("可红冲 " + moneyText(cap) + " 元，本次 " + moneyText(amount) + " 元");
        }
        String redInvoiceNo = requireRedInvoiceNo(request.redInvoiceNo());
        LocalDate redDate = parseRedDate(request.redDate());
        String reason = requireRedReason(request.reason());
        OrderInvoiceRed entity = new OrderInvoiceRed();
        entity.setRedNo(nextRedNo());
        entity.setInvoiceId(invoice.getId());
        entity.setOrderId(invoice.getOrderId());
        entity.setOrderNo(invoice.getOrderNo());
        entity.setInvoiceNo(invoice.getInvoiceNo());
        entity.setAmount(amount);
        entity.setRedInvoiceNo(redInvoiceNo);
        entity.setRedDate(redDate);
        entity.setReason(reason);
        entity.setCreatedBy(operator);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(entity.getCreatedAt());
        redMapper.insert(entity);
        BigDecimal total = redTotal.add(amount).setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
        int status = OrderInvoiceViews.redStatusOf(invoice.getStatus(), invoice.getAmount(), refunded, total);
        return new OrderInvoiceViews.RedResult(entity.getId(), entity.getRedNo(), amount, total,
                OrderInvoiceViews.redCapOf(invoice.getAmount(), refunded, total), status,
                OrderInvoiceViews.redStatusLabelOf(status));
    }

    /** 某张票的红冲记录（倒序，最多 50 条）。 */
    public List<OrderInvoiceViews.RedView> reds(Long invoiceId) {
        requireInvoice(invoiceId);
        return redsOf(invoiceId);
    }

    // ------------------------------------------------------------------ 内部

    /** 退款合计：整单退款会同时填商品额与运费，红冲按两者之和（与开票的价税合计同口径）。 */
    private static BigDecimal refundedTotalOf(Order order) {
        BigDecimal refunded = order.getRefundedAmount() == null ? ZERO : order.getRefundedAmount();
        BigDecimal freight = order.getRefundedFreight() == null ? ZERO : order.getRefundedFreight();
        return refunded.add(freight).setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
    }

    /** 一次 {@code IN} 取当前页订单的退款合计，不给每行一次单查。 */
    private Map<Long, BigDecimal> refundedTotalsOf(Collection<OrderInvoice> invoices) {
        Set<Long> orderIds = new HashSet<>();
        for (OrderInvoice invoice : invoices) {
            if (invoice.getOrderId() != null) {
                orderIds.add(invoice.getOrderId());
            }
        }
        if (orderIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, BigDecimal> out = new HashMap<>();
        for (Order order : orderMapper.selectBatchIds(orderIds)) {
            out.put(order.getId(), refundedTotalOf(order));
        }
        return out;
    }

    /** 一次 {@code IN} 取当前页每张票的已红冲累计。 */
    private Map<Long, BigDecimal> redTotalsOf(Collection<Long> invoiceIds) {
        if (invoiceIds == null || invoiceIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, BigDecimal> out = new HashMap<>();
        for (OrderInvoiceRedRow row : queryMapper.selectRedTotals(invoiceIds)) {
            out.put(row.invoiceId(), money(row.redTotal()));
        }
        return out;
    }

    private BigDecimal redTotalOf(Long invoiceId) {
        return redTotalsOf(List.of(invoiceId)).getOrDefault(invoiceId, ZERO);
    }

    /** 列表装配：退款合计与已红冲各一次 {@code IN}，行内只做纯计算。 */
    private List<OrderInvoiceViews.View> decorate(List<OrderInvoice> invoices) {
        if (invoices == null || invoices.isEmpty()) {
            return List.of();
        }
        Map<Long, BigDecimal> refunded = refundedTotalsOf(invoices);
        Map<Long, BigDecimal> reds = redTotalsOf(invoices.stream().map(OrderInvoice::getId).toList());
        List<OrderInvoiceViews.View> out = new ArrayList<>(invoices.size());
        for (OrderInvoice invoice : invoices) {
            out.add(OrderInvoiceViews.View.of(invoice, refunded.getOrDefault(invoice.getOrderId(), ZERO),
                    reds.getOrDefault(invoice.getId(), ZERO)));
        }
        return out;
    }

    private OrderInvoiceViews.View decorated(OrderInvoice invoice) {
        return decorate(List.of(invoice)).get(0);
    }

    private List<OrderInvoiceViews.RedView> redsOf(Long invoiceId) {
        return redMapper.selectList(new LambdaQueryWrapper<OrderInvoiceRed>()
                .eq(OrderInvoiceRed::getInvoiceId, invoiceId)
                .orderByDesc(OrderInvoiceRed::getId)
                .last("LIMIT 50")).stream().map(OrderInvoiceViews.RedView::of).toList();
    }

    /** 红冲单号：{@code RC + yyyyMMdd + 6 位当日序号}；撞号顺延（同退货单号做法）。 */
    private String nextRedNo() {
        String prefix = "RC" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        long seq = redMapper.selectCount(new LambdaQueryWrapper<OrderInvoiceRed>()
                .likeRight(OrderInvoiceRed::getRedNo, prefix)) + 1;
        for (int i = 0; i < 5; i++) {
            String candidate = prefix + String.format("%06d", seq + i);
            long used = redMapper.selectCount(new LambdaQueryWrapper<OrderInvoiceRed>()
                    .eq(OrderInvoiceRed::getRedNo, candidate));
            if (used == 0) {
                return candidate;
            }
        }
        throw new BizException("红冲单号生成失败，请重试");
    }

    private String requireRedInvoiceNo(String raw) {
        String text = trimToNull(raw);
        if (text == null) {
            throw new BizException("请填写红字发票号");
        }
        if (text.length() < 2 || text.length() > MAX_INVOICE_NO) {
            throw new BizException("红字发票号 2~" + MAX_INVOICE_NO + " 字");
        }
        return text;
    }

    private String requireRedReason(String raw) {
        String text = trimToNull(raw);
        if (text == null) {
            throw new BizException("请填写红冲原因");
        }
        if (text.length() < 2 || text.length() > MAX_REJECT_REASON) {
            throw new BizException("红冲原因 2~" + MAX_REJECT_REASON + " 字");
        }
        return text;
    }

    private LocalDate parseRedDate(String raw) {
        String text = raw == null ? "" : raw.trim();
        LocalDate date;
        if (text.isEmpty()) {
            date = LocalDate.now();
        } else {
            try {
                date = LocalDate.parse(text, DATE_FMT);
            } catch (DateTimeParseException e) {
                throw new BizException("红冲日期格式不正确");
            }
        }
        if (date.isAfter(LocalDate.now())) {
            throw new BizException("红冲日期不能晚于今天");
        }
        return date;
    }

    /**
     * 可开票金额：实付净额（含运费），下界 0。
     *
     * <p>整单退款会把 {@code refunded_amount} 填成商品额、{@code refunded_freight} 填成运费，
     * 两者都减才回到 0；部分退款只动前者。
     */
    static BigDecimal payableOf(Order order) {
        BigDecimal pay = order.getPayAmount() == null ? ZERO : order.getPayAmount();
        BigDecimal refunded = order.getRefundedAmount() == null ? ZERO : order.getRefundedAmount();
        BigDecimal refundedFreight = order.getRefundedFreight() == null ? ZERO : order.getRefundedFreight();
        BigDecimal payable = pay.subtract(refunded).subtract(refundedFreight);
        return payable.max(ZERO).setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
    }

    private void requirePayableStatus(Order order) {
        if (order.getPayTime() == null) {
            throw new BizException("订单未支付，无法申请开票");
        }
        int status = order.getStatus() == null ? 0 : order.getStatus();
        if (status != OrderStatus.PAID.getCode() && status != OrderStatus.SHIPPED.getCode()
                && status != OrderStatus.COMPLETED.getCode()) {
            throw new BizException("当前订单状态不支持申请开票");
        }
    }

    private Normalized normalize(OrderInvoiceRequests.Apply request) {
        Integer titleType = request.titleType();
        if (titleType == null || (titleType != OrderInvoice.TITLE_PERSONAL
                && titleType != OrderInvoice.TITLE_COMPANY)) {
            throw new BizException("抬头类型只能是 1（个人）或 2（企业）");
        }
        String title = request.title() == null ? "" : request.title().trim();
        if (title.isEmpty()) {
            throw new BizException("请填写发票抬头");
        }
        if (title.length() > MAX_TITLE) {
            throw new BizException("发票抬头最多 " + MAX_TITLE + " 字");
        }
        String taxNo = request.taxNo() == null ? "" : request.taxNo().trim().toUpperCase();
        if (titleType == OrderInvoice.TITLE_COMPANY) {
            if (taxNo.isEmpty()) {
                throw new BizException("企业抬头必须填写税号");
            }
            if (!TAX_NO.matcher(taxNo).matches()) {
                throw new BizException("税号格式不正确（15~20 位大写字母或数字）");
            }
        } else if (!taxNo.isEmpty()) {
            throw new BizException("个人抬头不需要税号");
        }
        String email = request.email() == null ? "" : request.email().trim();
        if (email.isEmpty()) {
            throw new BizException("请填写接收邮箱");
        }
        if (email.length() > MAX_EMAIL) {
            throw new BizException("邮箱最多 " + MAX_EMAIL + " 字");
        }
        if (!EMAIL.matcher(email).matches()) {
            throw new BizException("邮箱格式不正确");
        }
        Integer invoiceType = request.invoiceType();
        if (invoiceType == null || (invoiceType != OrderInvoice.TYPE_NORMAL
                && invoiceType != OrderInvoice.TYPE_SPECIAL)) {
            throw new BizException("发票类型只能是 1（电子普票）或 2（专票）");
        }
        if (titleType == OrderInvoice.TITLE_PERSONAL && invoiceType == OrderInvoice.TYPE_SPECIAL) {
            throw new BizException("个人抬头只能开电子普通发票");
        }
        String remark = request.remark() == null ? null : request.remark().trim();
        if (remark != null && remark.length() > MAX_REMARK) {
            throw new BizException("备注最多 " + MAX_REMARK + " 字");
        }
        return new Normalized(titleType, title, taxNo.isEmpty() ? null : taxNo, email, invoiceType);
    }

    private String requireInvoiceNo(String raw) {
        String invoiceNo = raw == null ? "" : raw.trim();
        if (invoiceNo.isEmpty()) {
            throw new BizException("请填写发票号");
        }
        if (invoiceNo.length() > MAX_INVOICE_NO) {
            throw new BizException("发票号最多 " + MAX_INVOICE_NO + " 字");
        }
        return invoiceNo;
    }

    private int resolveInvoiceType(Integer applyType, Integer issueType) {
        int type = issueType == null ? (applyType == null ? OrderInvoice.TYPE_NORMAL : applyType) : issueType;
        if (type != OrderInvoice.TYPE_NORMAL && type != OrderInvoice.TYPE_SPECIAL) {
            throw new BizException("发票类型只能是 1（电子普票）或 2（专票）");
        }
        return type;
    }

    private LocalDate parseIssuedAt(String raw) {
        String text = raw == null ? "" : raw.trim();
        LocalDate date;
        if (text.isEmpty()) {
            date = LocalDate.now();
        } else {
            try {
                date = LocalDate.parse(text, DATE_FMT);
            } catch (DateTimeParseException e) {
                throw new BizException("开票日期格式不正确");
            }
        }
        if (date.isAfter(LocalDate.now())) {
            throw new BizException("开票日期不能晚于今天");
        }
        return date;
    }

    private String normalizeUrl(String raw) {
        String url = trimToNull(raw);
        if (url == null) {
            return null;
        }
        if (url.length() > MAX_INVOICE_URL) {
            throw new BizException("发票链接最多 " + MAX_INVOICE_URL + " 字");
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new BizException("发票链接必须以 http:// 或 https:// 开头");
        }
        return url;
    }

    private OrderInvoice requireInvoice(Long invoiceId) {
        OrderInvoice invoice = invoiceMapper.selectById(invoiceId);
        if (invoice == null) {
            throw new BizException("申请不存在，请刷新后重试");
        }
        return invoice;
    }

    private OrderInvoice requireOwned(Long userId, Long invoiceId) {
        OrderInvoice invoice = requireInvoice(invoiceId);
        if (!Objects.equals(invoice.getUserId(), userId)) {
            throw new BizException("申请不存在，请刷新后重试");
        }
        return invoice;
    }

    private LambdaQueryWrapper<OrderInvoice> adminWrapper(Integer status, String keyword, String from, String to) {
        Integer st = normalizeStatus(status);
        String kw = normalizeKeyword(keyword);
        Range range = parseRange(from, to);
        return new LambdaQueryWrapper<OrderInvoice>()
                .eq(st != null, OrderInvoice::getStatus, st)
                .and(kw != null, q -> q.like(OrderInvoice::getOrderNo, kw)
                        .or().like(OrderInvoice::getTitle, kw)
                        .or().like(OrderInvoice::getInvoiceNo, kw))
                .ge(range.fromTime() != null, OrderInvoice::getCreatedAt, range.fromTime())
                .lt(range.toTimeExclusive() != null, OrderInvoice::getCreatedAt, range.toTimeExclusive())
                .orderByDesc(OrderInvoice::getId);
    }

    private Integer normalizeStatus(Integer status) {
        if (status == null) {
            return null;
        }
        if (status < OrderInvoice.STATUS_PENDING || status > OrderInvoice.STATUS_CANCELED) {
            throw new BizException("状态只能是 0（待开票）、1（已开票）、2（已驳回）或 3（已撤销）");
        }
        return status;
    }

    private String normalizeKeyword(String keyword) {
        String kw = trimToNull(keyword);
        if (kw == null) {
            return null;
        }
        if (kw.length() > MAX_KEYWORD) {
            throw new BizException("关键词最多 " + MAX_KEYWORD + " 字");
        }
        return kw;
    }

    /** 日期区间：两端都可空，左闭右开，倒挂拒绝。 */
    private Range parseRange(String from, String to) {
        LocalDate start = parseDate(from);
        LocalDate end = parseDate(to);
        if (start != null && end != null && start.isAfter(end)) {
            throw new BizException("起始日期不能晚于结束日期");
        }
        return new Range(start == null ? null : start.atStartOfDay(),
                end == null ? null : end.plusDays(1).atStartOfDay());
    }

    private LocalDate parseDate(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(text, DATE_FMT);
        } catch (DateTimeParseException e) {
            throw new BizException("日期格式不正确");
        }
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? ZERO : value.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
    }

    private static String moneyText(BigDecimal value) {
        return money(value).toPlainString();
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        return text.isEmpty() ? null : text;
    }

    private static String nullToEmpty(String raw) {
        return raw == null ? "" : raw;
    }

    private record Normalized(int titleType, String title, String taxNo, String email, int invoiceType) {
    }

    private record Range(LocalDateTime fromTime, LocalDateTime toTimeExclusive) {
    }
}
