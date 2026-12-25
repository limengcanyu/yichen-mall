package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.dto.PurchaseReturnRequests;
import com.yichen.mall.replenish.dto.PurchaseReturnViews;
import com.yichen.mall.replenish.entity.PurchaseReturn;
import com.yichen.mall.replenish.entity.PurchaseReturnItem;
import com.yichen.mall.replenish.entity.ReplenishOrder;
import com.yichen.mall.replenish.entity.ReplenishReceipt;
import com.yichen.mall.replenish.entity.ReplenishReceiptItem;
import com.yichen.mall.replenish.mapper.PurchaseReturnItemMapper;
import com.yichen.mall.replenish.mapper.PurchaseReturnMapper;
import com.yichen.mall.replenish.mapper.ReplenishOrderMapper;
import com.yichen.mall.replenish.mapper.ReplenishReceiptItemMapper;
import com.yichen.mall.replenish.mapper.ReplenishReceiptMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 采购退货（M59）：把到货拒收件变成可追溯的退货单。
 *
 * <p>六条硬口径：
 * <ol>
 *   <li><b>额度锚在到货明细行</b>：{@code 可退 = rejected_qty − returned_qty}，
 *       不是补货明细行——同一补货明细可能分多次到货，每批拒收是不同货；</li>
 *   <li><b>累计走条件 UPDATE</b>：{@link ReplenishReceiptItemMapper#addReturned} 的 WHERE 里守额度，
 *       先查再写会在并发下把同一批拒收退两次；</li>
 *   <li><b>不动库存、不写流水</b>：拒收件从未入库，退货是纯单据流，写一条出库流水会把库存写成负数；</li>
 *   <li><b>状态只走条件更新</b>：{@code status = 0} 才生效，确认/取消都幂等回查；</li>
 *   <li><b>已退货不可取消</b>：货已经出门，取消只会把额度放回去；</li>
 *   <li><b>不自动建单</b>：由管理端在补货单详情的拒收行上主动发起。</li>
 * </ol>
 */
@Service
public class PurchaseReturnService {

    /** 备注上限（与 DTO 一致，服务层再兜一道）。 */
    private static final int MAX_REMARK = 255;

    /** 退货原因上限。 */
    private static final int MAX_REASON = 100;

    /** 列表默认页大小。 */
    private static final long DEFAULT_PAGE_SIZE = 10;

    /** 关键词上限（与其它列表一致）。 */
    private static final int MAX_KEYWORD = 32;

    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    private final PurchaseReturnMapper returnMapper;
    private final PurchaseReturnItemMapper returnItemMapper;
    private final ReplenishOrderMapper orderMapper;
    private final ReplenishReceiptMapper receiptMapper;
    private final ReplenishReceiptItemMapper receiptItemMapper;

    public PurchaseReturnService(PurchaseReturnMapper returnMapper,
                                 PurchaseReturnItemMapper returnItemMapper,
                                 ReplenishOrderMapper orderMapper,
                                 ReplenishReceiptMapper receiptMapper,
                                 ReplenishReceiptItemMapper receiptItemMapper) {
        this.returnMapper = returnMapper;
        this.returnItemMapper = returnItemMapper;
        this.orderMapper = orderMapper;
        this.receiptMapper = receiptMapper;
        this.receiptItemMapper = receiptItemMapper;
    }

    /** 退货单列表（按 id 倒序，{@code from}/{@code to} 都是日期且 {@code to} 含当天）。 */
    public PageResult<PurchaseReturnViews.ReturnView> list(Integer status, Long orderId, Long supplierId,
                                                           String keyword, LocalDate from, LocalDate to,
                                                           long pageNo, long pageSize) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BizException("开始日期不能晚于结束日期");
        }
        String kw = trimToNull(keyword);
        if (kw != null && kw.length() > MAX_KEYWORD) {
            throw new BizException("关键词最多 " + MAX_KEYWORD + " 字");
        }
        LambdaQueryWrapper<PurchaseReturn> wrapper = new LambdaQueryWrapper<PurchaseReturn>()
                .eq(status != null, PurchaseReturn::getStatus, status)
                .eq(orderId != null, PurchaseReturn::getOrderId, orderId)
                .eq(supplierId != null, PurchaseReturn::getSupplierId, supplierId)
                .and(kw != null, w -> w.like(PurchaseReturn::getReturnNo, kw)
                        .or().like(PurchaseReturn::getReplenishNo, kw))
                .ge(from != null, PurchaseReturn::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, PurchaseReturn::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .orderByDesc(PurchaseReturn::getId);
        Page<PurchaseReturn> page = returnMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)), wrapper);
        if (page.getRecords().isEmpty()) {
            return PageResult.of(page.getTotal(), List.of());
        }
        Map<Long, Integer> counts = itemCounts(page.getRecords().stream().map(PurchaseReturn::getId).toList());
        return PageResult.of(page.getTotal(), page.getRecords().stream()
                .map(r -> PurchaseReturnViews.ReturnView.of(r, counts.getOrDefault(r.getId(), 0)))
                .toList());
    }

    /** 退货单详情：头 + 明细（按 id 升序）。 */
    public PurchaseReturnViews.ReturnDetailView detail(Long id) {
        PurchaseReturn entity = requireReturn(id);
        List<PurchaseReturnItem> items = returnItemMapper.selectList(
                new LambdaQueryWrapper<PurchaseReturnItem>()
                        .eq(PurchaseReturnItem::getReturnId, id)
                        .orderByAsc(PurchaseReturnItem::getId));
        return new PurchaseReturnViews.ReturnDetailView(
                PurchaseReturnViews.ReturnView.of(entity, items.size()),
                items.stream().map(PurchaseReturnViews.ReturnItemView::of).toList());
    }

    /**
     * 某补货单的可退清单：按到货明细行出「这批拒收还剩多少可退」，只出可退 > 0 的行。
     *
     * <p>这是建单时管理端唯一的数据来源，也是「可退额度」算法的唯一实现。
     */
    public List<PurchaseReturnViews.ReturnableRow> returnable(Long orderId) {
        requireOrder(orderId);
        List<ReplenishReceipt> receipts = receiptMapper.selectList(new LambdaQueryWrapper<ReplenishReceipt>()
                .eq(ReplenishReceipt::getOrderId, orderId)
                .orderByDesc(ReplenishReceipt::getId));
        if (receipts.isEmpty()) {
            return List.of();
        }
        Map<Long, ReplenishReceipt> receiptById = receipts.stream()
                .collect(Collectors.toMap(ReplenishReceipt::getId, r -> r));
        List<ReplenishReceiptItem> rows = receiptItemMapper.selectList(
                new LambdaQueryWrapper<ReplenishReceiptItem>()
                        .in(ReplenishReceiptItem::getReceiptId, receiptById.keySet())
                        .orderByDesc(ReplenishReceiptItem::getId));
        List<PurchaseReturnViews.ReturnableRow> out = new ArrayList<>();
        for (ReplenishReceiptItem row : rows) {
            int rejected = nz(row.getRejectedQty());
            int returned = nz(row.getReturnedQty());
            int returnable = Math.max(rejected - returned, 0);
            if (returnable <= 0) {
                continue;
            }
            ReplenishReceipt receipt = receiptById.get(row.getReceiptId());
            out.add(new PurchaseReturnViews.ReturnableRow(row.getId(), row.getReceiptId(),
                    receipt == null ? null : receipt.getReceiptNo(),
                    receipt == null ? null : receipt.getCreatedAt(),
                    row.getOrderItemId(), row.getSkuId(), row.getSkuNo(), row.getSkuName(),
                    rejected, returned, returnable));
        }
        return out;
    }

    /**
     * 建单：校验 → 逐行抢额度（条件 UPDATE）→ 写单头与明细（同一事务）。
     *
     * @param request  补货单 + 明细行件数 + 原因
     * @param operator 建单人
     */
    @Transactional(rollbackFor = Exception.class)
    public PurchaseReturnViews.CreateResult create(PurchaseReturnRequests.Create request, String operator) {
        ReplenishOrder order = requireOrder(request.orderId());
        String reason = requireText(request.reason(), MAX_REASON, "退货原因");
        String remark = trimToNull(request.remark());
        if (remark != null && remark.length() > MAX_REMARK) {
            throw new BizException("备注最多 " + MAX_REMARK + " 字");
        }

        Map<Long, Integer> wanted = normalizeLines(request.items());
        Map<Long, ReplenishReceiptItem> rows = receiptItemsOf(wanted.keySet());
        Map<Long, ReplenishReceipt> receipts = receiptsOfRows(rows.values());

        // 预检：先把所有行校验完，报错更清楚（真正的额度仍由下面的条件 UPDATE 守）
        for (Map.Entry<Long, Integer> entry : wanted.entrySet()) {
            ReplenishReceiptItem row = rows.get(entry.getKey());
            if (row == null) {
                throw new BizException("到货行不存在：" + entry.getKey());
            }
            ReplenishReceipt receipt = receipts.get(row.getReceiptId());
            if (receipt == null || !Objects.equals(receipt.getOrderId(), order.getId())) {
                throw new BizException(nameOf(row) + " 不属于补货单 " + order.getReplenishNo());
            }
            int remain = Math.max(nz(row.getRejectedQty()) - nz(row.getReturnedQty()), 0);
            if (entry.getValue() > remain) {
                throw new BizException(nameOf(row) + " 可退 " + remain + " 件，本次填了 "
                        + entry.getValue() + " 件，请刷新后重试");
            }
        }

        for (Map.Entry<Long, Integer> entry : wanted.entrySet()) {
            int affected = receiptItemMapper.addReturned(entry.getKey(), entry.getValue());
            if (affected == 0) {
                ReplenishReceiptItem latest = receiptItemMapper.selectById(entry.getKey());
                int remain = latest == null ? 0
                        : Math.max(nz(latest.getRejectedQty()) - nz(latest.getReturnedQty()), 0);
                throw new BizException(nameOf(rows.get(entry.getKey())) + " 可退 " + remain
                        + " 件，建单失败，请刷新后重试");
            }
        }

        int totalQty = wanted.values().stream().mapToInt(Integer::intValue).sum();
        PurchaseReturn entity = new PurchaseReturn();
        entity.setReturnNo(nextReturnNo());
        entity.setOrderId(order.getId());
        entity.setReplenishNo(order.getReplenishNo());
        entity.setSupplierId(order.getSupplierId());
        entity.setSupplierName(order.getSupplierName());
        entity.setStatus(PurchaseReturn.STATUS_PENDING);
        entity.setTotalQty(totalQty);
        entity.setReason(reason);
        entity.setRemark(remark);
        entity.setCreatedBy(operator);
        returnMapper.insert(entity);

        for (Map.Entry<Long, Integer> entry : wanted.entrySet()) {
            ReplenishReceiptItem row = rows.get(entry.getKey());
            ReplenishReceipt receipt = receipts.get(row.getReceiptId());
            PurchaseReturnItem item = new PurchaseReturnItem();
            item.setReturnId(entity.getId());
            item.setReceiptItemId(row.getId());
            item.setReceiptId(row.getReceiptId());
            item.setReceiptNo(receipt == null ? null : receipt.getReceiptNo());
            item.setOrderItemId(row.getOrderItemId());
            item.setSkuId(row.getSkuId());
            item.setSkuNo(row.getSkuNo());
            item.setSkuName(row.getSkuName());
            item.setRejectedQty(nz(row.getRejectedQty()));
            item.setReturnQty(entry.getValue());
            returnItemMapper.insert(item);
        }
        return new PurchaseReturnViews.CreateResult(entity.getId(), entity.getReturnNo(), totalQty,
                PurchaseReturn.STATUS_PENDING, PurchaseReturnViews.labelOf(PurchaseReturn.STATUS_PENDING));
    }

    /** 确认已退：{@code 0 → 1}，幂等（已是已退货直接返回当前单）。 */
    @Transactional(rollbackFor = Exception.class)
    public PurchaseReturnViews.ReturnView confirm(Long id, String operator) {
        PurchaseReturn entity = requireReturn(id);
        int rows = returnMapper.update(null, new LambdaUpdateWrapper<PurchaseReturn>()
                .eq(PurchaseReturn::getId, id)
                .eq(PurchaseReturn::getStatus, PurchaseReturn.STATUS_PENDING)
                .set(PurchaseReturn::getStatus, PurchaseReturn.STATUS_FINISHED)
                .set(PurchaseReturn::getFinishedBy, operator)
                .set(PurchaseReturn::getFinishedAt, LocalDateTime.now()));
        if (rows == 0) {
            PurchaseReturn latest = requireReturn(id);
            if (Integer.valueOf(PurchaseReturn.STATUS_FINISHED).equals(latest.getStatus())) {
                return headOf(latest);
            }
            throw new BizException("只有「待退货」的退货单可以确认，当前状态："
                    + PurchaseReturnViews.labelOf(latest.getStatus()));
        }
        return headOf(requireReturn(entity.getId()));
    }

    /** 取消：{@code 0 → 2}，回减已退额度；已退货不可取消。 */
    @Transactional(rollbackFor = Exception.class)
    public PurchaseReturnViews.ReturnView cancel(Long id, String operator) {
        PurchaseReturn entity = requireReturn(id);
        int rows = returnMapper.update(null, new LambdaUpdateWrapper<PurchaseReturn>()
                .eq(PurchaseReturn::getId, id)
                .eq(PurchaseReturn::getStatus, PurchaseReturn.STATUS_PENDING)
                .set(PurchaseReturn::getStatus, PurchaseReturn.STATUS_CANCELED)
                .set(PurchaseReturn::getCanceledBy, operator)
                .set(PurchaseReturn::getCanceledAt, LocalDateTime.now()));
        if (rows == 0) {
            PurchaseReturn latest = requireReturn(id);
            if (Integer.valueOf(PurchaseReturn.STATUS_CANCELED).equals(latest.getStatus())) {
                return headOf(latest);
            }
            throw new BizException("只有「待退货」的退货单可以取消，当前状态："
                    + PurchaseReturnViews.labelOf(latest.getStatus()));
        }
        List<PurchaseReturnItem> items = returnItemMapper.selectList(
                new LambdaQueryWrapper<PurchaseReturnItem>().eq(PurchaseReturnItem::getReturnId, id));
        for (PurchaseReturnItem item : items) {
            int affected = receiptItemMapper.releaseReturned(item.getReceiptItemId(), nz(item.getReturnQty()));
            if (affected == 0) {
                throw new BizException(nameOf(item) + " 的已退件数已变动，取消失败，请刷新后重试");
            }
        }
        return headOf(requireReturn(entity.getId()));
    }

    // ---------- 内部 ----------

    /** 明细行数：一次 IN 查询按 return_id 分组，避免列表每行一次 count。 */
    private Map<Long, Integer> itemCounts(Collection<Long> returnIds) {
        if (returnIds.isEmpty()) {
            return Map.of();
        }
        return returnItemMapper.selectList(new LambdaQueryWrapper<PurchaseReturnItem>()
                        .select(PurchaseReturnItem::getReturnId)
                        .in(PurchaseReturnItem::getReturnId, returnIds))
                .stream()
                .filter(item -> item.getReturnId() != null)
                .collect(Collectors.groupingBy(PurchaseReturnItem::getReturnId,
                        Collectors.collectingAndThen(Collectors.counting(), Long::intValue)));
    }

    /** 明细归一去重保序：同一到货行只能填一次。 */
    private static Map<Long, Integer> normalizeLines(List<PurchaseReturnRequests.Item> items) {
        if (items == null || items.isEmpty()) {
            throw new BizException("至少要退一行");
        }
        if (items.size() > 50) {
            throw new BizException("一张单最多 50 行");
        }
        Map<Long, Integer> wanted = new LinkedHashMap<>();
        for (PurchaseReturnRequests.Item item : items) {
            if (item == null || item.receiptItemId() == null) {
                throw new BizException("请选择要退的到货行");
            }
            Integer qty = item.returnQty();
            if (qty == null || qty <= 0) {
                throw new BizException("退货件数至少 1 件");
            }
            if (wanted.putIfAbsent(item.receiptItemId(), qty) != null) {
                throw new BizException("同一到货行只能填一次：" + item.receiptItemId());
            }
        }
        return wanted;
    }

    private Map<Long, ReplenishReceiptItem> receiptItemsOf(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return receiptItemMapper.selectList(new LambdaQueryWrapper<ReplenishReceiptItem>()
                        .in(ReplenishReceiptItem::getId, ids))
                .stream()
                .collect(Collectors.toMap(ReplenishReceiptItem::getId, r -> r));
    }

    private Map<Long, ReplenishReceipt> receiptsOfRows(Collection<ReplenishReceiptItem> rows) {
        List<Long> ids = rows.stream().map(ReplenishReceiptItem::getReceiptId)
                .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return receiptMapper.selectList(new LambdaQueryWrapper<ReplenishReceipt>()
                        .in(ReplenishReceipt::getId, ids))
                .stream()
                .collect(Collectors.toMap(ReplenishReceipt::getId, r -> r));
    }

    private PurchaseReturn requireReturn(Long id) {
        PurchaseReturn entity = id == null ? null : returnMapper.selectById(id);
        if (entity == null) {
            throw new BizException("退货单不存在：" + id);
        }
        return entity;
    }

    private ReplenishOrder requireOrder(Long id) {
        ReplenishOrder order = id == null ? null : orderMapper.selectById(id);
        if (order == null) {
            throw new BizException("补货单不存在：" + id);
        }
        return order;
    }

    private PurchaseReturnViews.ReturnView headOf(PurchaseReturn entity) {
        int itemCount = itemCounts(List.of(entity.getId())).getOrDefault(entity.getId(), 0);
        return PurchaseReturnViews.ReturnView.of(entity, itemCount);
    }

    /** 退货单号：{@code PT + yyyyMMdd + 6 位当日序号}；撞号顺延（同到货单号做法）。 */
    private String nextReturnNo() {
        String prefix = "PT" + LocalDate.now().format(DAY);
        long seq = returnMapper.selectCount(new LambdaQueryWrapper<PurchaseReturn>()
                .likeRight(PurchaseReturn::getReturnNo, prefix)) + 1;
        for (int i = 0; i < 5; i++) {
            String candidate = prefix + String.format("%06d", seq + i);
            long used = returnMapper.selectCount(new LambdaQueryWrapper<PurchaseReturn>()
                    .eq(PurchaseReturn::getReturnNo, candidate));
            if (used == 0) {
                return candidate;
            }
        }
        throw new BizException("退货单号生成失败，请重试");
    }

    private static String requireText(String value, int max, String label) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            throw new BizException(label + "必填");
        }
        if (trimmed.length() > max) {
            throw new BizException(label + "最多 " + max + " 字");
        }
        return trimmed;
    }

    private static String nameOf(ReplenishReceiptItem row) {
        if (row == null) {
            return "该到货行";
        }
        String no = row.getSkuNo();
        return "「" + (no == null || no.isBlank() ? row.getSkuName() : no) + "」";
    }

    private static String nameOf(PurchaseReturnItem item) {
        String no = item.getSkuNo();
        return "「" + (no == null || no.isBlank() ? item.getSkuName() : no) + "」";
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }
}
