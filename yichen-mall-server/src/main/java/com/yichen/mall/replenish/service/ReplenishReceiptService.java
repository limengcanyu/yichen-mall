package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.service.SkuStockService;
import com.yichen.mall.replenish.dto.ReplenishRequests;
import com.yichen.mall.replenish.dto.ReplenishViews;
import com.yichen.mall.replenish.entity.ReplenishOrder;
import com.yichen.mall.replenish.entity.ReplenishOrderItem;
import com.yichen.mall.replenish.entity.ReplenishReceipt;
import com.yichen.mall.replenish.entity.ReplenishReceiptItem;
import com.yichen.mall.replenish.entity.ReplenishRule;
import com.yichen.mall.replenish.mapper.PayableQueryMapper;
import com.yichen.mall.replenish.mapper.ReplenishOrderItemMapper;
import com.yichen.mall.replenish.mapper.ReplenishOrderMapper;
import com.yichen.mall.replenish.mapper.ReplenishReceiptItemMapper;
import com.yichen.mall.replenish.mapper.ReplenishReceiptMapper;
import com.yichen.mall.replenish.mapper.ReplenishRuleMapper;
import com.yichen.mall.replenish.mapper.SupplierBriefRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 采购到货回填（M56）。
 *
 * <p>补货单 M55 只记采购意向、不碰库存；货到了在这里登记，登记一件就真入库一件。五条硬口径：
 * <ol>
 *   <li><b>只有「已下单(1)」「部分到货(3)」能登记</b>，待下单还没采购、已取消、已到货都拒绝；</li>
 *   <li><b>超收一律拒</b>：逐行 {@code arrived + n <= suggest}，并发靠
 *       {@code ReplenishOrderItemMapper.addArrived} 的条件 UPDATE 兜底，0 行整单回滚；</li>
 *   <li><b>不做冲销</b>：登记错了不在到货单上改数，走管理端批量调库存（留「人工调整」流水）；</li>
 *   <li><b>库存只走 {@link SkuStockService#receive}</b>：可用 +n 且写 {@code 采购入库(8)} 流水，
 *       这里不直接碰 {@code SkuMapper.adjustStock}；</li>
 *   <li><b>状态现算</b>：全部到齐 → 已到货(4) 并写 {@code received_at}（只写第一次），
 *       否则 → 部分到货(3)。状态与件数都用条件 UPDATE（{@code status in (1,3)}）抢流转权；</li>
 *   <li><b>入库只认合格 + 让步（M58）</b>：到货行拆 {@code qualified / conceded / rejected}，
 *       三者之和恒等于实到；拒收件数只留痕，不入 {@code stock}、不写流水、不改状态机，
 *       {@code arrived = received + rejected} 由同一条条件 UPDATE 原子维护。</li>
 * </ol>
 */
@Service
public class ReplenishReceiptService {

    /** 备注上限（与 DTO 一致，服务层再兜一道）。 */
    private static final int MAX_REMARK = 200;

    /** 详情里最多回多少条到货记录。 */
    private static final int MAX_RECEIPTS_IN_DETAIL = 20;

    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    private final ReplenishOrderMapper orderMapper;
    private final ReplenishOrderItemMapper itemMapper;
    private final ReplenishReceiptMapper receiptMapper;
    private final ReplenishReceiptItemMapper receiptItemMapper;
    private final ReplenishRuleMapper ruleMapper;
    private final SkuMapper skuMapper;
    private final SkuStockService skuStockService;
    private final PayableQueryMapper payableQueryMapper;

    public ReplenishReceiptService(ReplenishOrderMapper orderMapper,
                                   ReplenishOrderItemMapper itemMapper,
                                   ReplenishReceiptMapper receiptMapper,
                                   ReplenishReceiptItemMapper receiptItemMapper,
                                   ReplenishRuleMapper ruleMapper,
                                   SkuMapper skuMapper,
                                   SkuStockService skuStockService,
                                   PayableQueryMapper payableQueryMapper) {
        this.orderMapper = orderMapper;
        this.itemMapper = itemMapper;
        this.receiptMapper = receiptMapper;
        this.receiptItemMapper = receiptItemMapper;
        this.ruleMapper = ruleMapper;
        this.skuMapper = skuMapper;
        this.skuStockService = skuStockService;
        this.payableQueryMapper = payableQueryMapper;
    }

    /** 到货时要快照的账期天数（M71）：读供应商主数据当前值；没挂供应商返回 null（读时按 30 天）。 */
    private Integer paymentDaysOf(Long supplierId) {
        if (supplierId == null) {
            return null;
        }
        SupplierBriefRow brief = payableQueryMapper.selectSupplierBrief(supplierId);
        return brief == null ? null : brief.paymentDays();
    }

    /**
     * 登记到货：校验 → 明细条件累加 → 写到货单 → 刷单头状态 → 库存入库（同一事务）。
     *
     * @param orderId  补货单 ID
     * @param request  明细行与本次到货件数
     * @param operator 登记人
     */
    @Transactional(rollbackFor = Exception.class)
    public ReplenishViews.ReceiveResult receive(Long orderId, ReplenishRequests.ReceiptCreate request,
                                                String operator) {
        if (request == null) {
            throw new BizException("请至少填写一行到货");
        }
        validateRemark(request.remark());
        ReplenishOrder order = requireOrder(orderId);
        Integer status = order.getStatus();
        boolean receivable = Integer.valueOf(ReplenishService.STATUS_ORDERED).equals(status)
                || Integer.valueOf(ReplenishService.STATUS_PARTIAL).equals(status);
        if (!receivable) {
            throw new BizException("只有「已下单」「部分到货」的补货单可以登记到货，当前状态："
                    + ReplenishViews.OrderView.labelOf(status));
        }

        List<ReplenishRequests.ReceiptItem> lines = normalizeLines(request.items());
        Map<Long, ReplenishOrderItem> rows = itemsOfOrder(orderId);
        Map<Long, ReplenishRule> rules = rulesOfRows(rows.values());

        // 预检：先把所有行校验完，避免写了一半才发现某行超收（虽然事务会回滚，但报错更清楚）
        List<Plan> plans = new ArrayList<>();
        for (ReplenishRequests.ReceiptItem line : lines) {
            ReplenishOrderItem row = rows.get(line.orderItemId());
            if (row == null) {
                throw new BizException("补货明细行不存在或不属于该补货单：" + line.orderItemId());
            }
            int suggest = nz(row.getSuggestQty());
            int arrived = nz(row.getArrivedQty());
            int qty = nz(line.arrivedQty());
            if (arrived + qty > suggest) {
                throw new BizException(nameOf(row) + " 剩余可到 " + Math.max(suggest - arrived, 0)
                        + " 件，本次填了 " + qty + " 件");
            }
            Sku sku = row.getSkuId() == null ? null : skuMapper.selectById(row.getSkuId());
            if (sku == null) {
                throw new BizException(nameOf(row) + " 已删除，无法登记到货（错数请走批量调库存）");
            }
            plans.add(inspectSplit(row, qty, line, rules.get(row.getSkuId())));
        }
        int totalQty = plans.stream().mapToInt(Plan::arrived).sum();
        int totalReceived = plans.stream().mapToInt(Plan::received).sum();
        int totalRejected = plans.stream().mapToInt(Plan::rejected).sum();
        String receiptNo = nextReceiptNo();
        String remark = trimToNull(request.remark());

        // 明细累加：一条条件 UPDATE 同时守 arrived/received/rejected（拆三次写会留下坏数据）
        for (Plan plan : plans) {
            int affected = itemMapper.addArrived(plan.row().getId(), plan.arrived(),
                    plan.received(), plan.rejected());
            if (affected == 0) {
                ReplenishOrderItem latest = itemMapper.selectById(plan.row().getId());
                int remain = latest == null ? 0
                        : Math.max(nz(latest.getSuggestQty()) - nz(latest.getArrivedQty()), 0);
                throw new BizException(nameOf(plan.row()) + " 剩余可到 " + remain
                        + " 件，登记失败，请刷新后重试");
            }
        }

        ReplenishReceipt receipt = new ReplenishReceipt();
        receipt.setReceiptNo(receiptNo);
        receipt.setOrderId(order.getId());
        receipt.setReplenishNo(order.getReplenishNo());
        receipt.setArrivedQty(totalQty);
        // M71：账期在到货时快照，之后改供应商账期不影响这张单；没挂供应商的补货单快照为空（读时按 30 天）
        receipt.setPaymentDays(paymentDaysOf(order.getSupplierId()));
        receipt.setRemark(remark);
        receipt.setCreatedBy(operator);
        receiptMapper.insert(receipt);
        for (Plan plan : plans) {
            ReplenishReceiptItem item = new ReplenishReceiptItem();
            item.setReceiptId(receipt.getId());
            item.setOrderItemId(plan.row().getId());
            item.setSkuId(plan.row().getSkuId());
            item.setSkuNo(plan.row().getSkuNo());
            item.setSkuName(plan.row().getSkuName());
            item.setArrivedQty(plan.arrived());
            item.setQualifiedQty(plan.qualified());
            item.setConcededQty(plan.conceded());
            item.setRejectedQty(plan.rejected());
            receiptItemMapper.insert(item);
        }

        refreshOrderProgress(order.getId(), order.getStatus());
        for (Plan plan : plans) {
            // 只入库合格 + 让步；全拒收的行不调 receive，因此不写采购入库流水（零件流水是噪音）
            if (plan.received() > 0) {
                skuStockService.receive(plan.row().getSkuId(), plan.received(), order.getReplenishNo(),
                        operator, receiptNo);
            }
        }

        ReplenishOrder latest = requireOrder(orderId);
        List<ReplenishOrderItem> latestItems = itemMapper.selectList(new LambdaQueryWrapper<ReplenishOrderItem>()
                .eq(ReplenishOrderItem::getOrderId, orderId)
                .orderByAsc(ReplenishOrderItem::getSkuId));
        // M61：本次入库金额 = Σ (合格 + 让步) × 补货明细上的成本价快照；任一缺价即 null
        java.math.BigDecimal receivedAmount = PurchaseAmounts.totalOf(plans.stream()
                .map(plan -> PurchaseAmounts.amountOf(plan.received(), plan.row().getCostPrice()))
                .toList());
        int missing = (int) latestItems.stream().filter(item -> item.getCostPrice() == null).count();
        return new ReplenishViews.ReceiveResult(receipt.getId(), receiptNo, totalQty,
                totalReceived, totalRejected,
                ReplenishViews.OrderView.of(latest, missing),
                latestItems.stream().map(item -> {
                    ReplenishRule rule = rules.get(item.getSkuId());
                    return ReplenishViews.OrderItemView.of(item,
                            rule == null ? null : rule.getInspectRequired());
                }).toList(),
                receivedAmount);
    }

    /** 某补货单的到货记录：最近 20 条、按 id 倒序，每条带自己的明细行（不带金额）。 */
    public List<ReplenishViews.ReceiptView> receiptsOf(Long orderId) {
        return receiptsOf(orderId, java.util.Map.of());
    }

    /**
     * 某补货单的到货记录（M61 起带金额）。
     *
     * @param unitPrices 补货明细行 ID → 成本价快照；缺的行走「未维护成本价」语义（金额为空）
     */
    public List<ReplenishViews.ReceiptView> receiptsOf(Long orderId, java.util.Map<Long, java.math.BigDecimal> unitPrices) {
        if (orderId == null) {
            return List.of();
        }
        List<ReplenishReceipt> receipts = receiptMapper.selectList(new LambdaQueryWrapper<ReplenishReceipt>()
                .eq(ReplenishReceipt::getOrderId, orderId)
                .orderByDesc(ReplenishReceipt::getId)
                .last("LIMIT " + MAX_RECEIPTS_IN_DETAIL));
        if (receipts.isEmpty()) {
            return List.of();
        }
        List<Long> ids = receipts.stream().map(ReplenishReceipt::getId).toList();
        Map<Long, List<ReplenishReceiptItem>> grouped = receiptItemMapper.selectList(
                        new LambdaQueryWrapper<ReplenishReceiptItem>()
                                .in(ReplenishReceiptItem::getReceiptId, ids)
                                .orderByAsc(ReplenishReceiptItem::getId))
                .stream()
                .collect(Collectors.groupingBy(ReplenishReceiptItem::getReceiptId));
        return receipts.stream()
                .map(r -> ReplenishViews.ReceiptView.of(r, grouped.getOrDefault(r.getId(), List.of()), unitPrices))
                .toList();
    }

    // ---------- 内部 ----------

    /** 单头到货进度重算：Σ 明细现算，全到齐 → 4（写首次 received_at），否则 → 3。 */
    private void refreshOrderProgress(Long orderId, Integer before) {
        List<ReplenishOrderItem> items = itemMapper.selectList(new LambdaQueryWrapper<ReplenishOrderItem>()
                .eq(ReplenishOrderItem::getOrderId, orderId));
        int arrivedTotal = items.stream().mapToInt(i -> nz(i.getArrivedQty())).sum();
        int receivedTotal = items.stream().mapToInt(i -> nz(i.getReceivedQty())).sum();
        int rejectedTotal = items.stream().mapToInt(i -> nz(i.getRejectedQty())).sum();
        int suggestTotal = items.stream().mapToInt(i -> nz(i.getSuggestQty())).sum();
        boolean allArrived = arrivedTotal >= suggestTotal;
        LambdaUpdateWrapper<ReplenishOrder> wrapper = new LambdaUpdateWrapper<ReplenishOrder>()
                .eq(ReplenishOrder::getId, orderId)
                .in(ReplenishOrder::getStatus, ReplenishService.STATUS_ORDERED, ReplenishService.STATUS_PARTIAL)
                .set(ReplenishOrder::getArrivedQty, arrivedTotal)
                .set(ReplenishOrder::getReceivedQty, receivedTotal)
                .set(ReplenishOrder::getRejectedQty, rejectedTotal)
                .set(ReplenishOrder::getStatus,
                        allArrived ? ReplenishService.STATUS_RECEIVED : ReplenishService.STATUS_PARTIAL);
        if (allArrived) {
            wrapper.setSql("received_at = IFNULL(received_at, NOW())");
        }
        int rows = orderMapper.update(null, wrapper);
        if (rows == 0) {
            throw new BizException("补货单状态已被其他操作改变，请刷新后重试（登记前状态：" + before + "）");
        }
    }

    /**
     * 按行拆检验数（M58）：免检行必须不填检验字段、全部视为合格；需检行必须填且三数和 = 实到。
     *
     * <p>免检行不允许只入一部分：若真要「到 100 只收 90」，就把该 SKU 的规则打开需检，
     * 否则「免检 = 全部合格」与「免检也能部分入库」会变成两套口径。
     */
    private static Plan inspectSplit(ReplenishOrderItem row, int arrived, ReplenishRequests.ReceiptItem line,
                                     ReplenishRule rule) {
        boolean inspect = rule != null && Integer.valueOf(1).equals(rule.getInspectRequired());
        if (!inspect) {
            if (line.qualifiedQty() != null || line.concededQty() != null || line.rejectedQty() != null) {
                throw new BizException(nameOf(row) + " 未开启到货质检，请勿填写合格 / 让步 / 拒收件数");
            }
            return new Plan(row, arrived, arrived, 0, 0);
        }
        if (line.qualifiedQty() == null && line.concededQty() == null && line.rejectedQty() == null) {
            throw new BizException(nameOf(row) + " 需要到货质检，请填写合格 / 让步 / 拒收件数");
        }
        int qualified = nz(line.qualifiedQty());
        int conceded = nz(line.concededQty());
        int rejected = nz(line.rejectedQty());
        if (qualified < 0 || conceded < 0 || rejected < 0) {
            throw new BizException(nameOf(row) + " 合格 / 让步 / 拒收件数不能为负数");
        }
        if (qualified + conceded + rejected != arrived) {
            throw new BizException(nameOf(row) + " 合格 + 让步 + 拒收需等于本次到货 " + arrived
                    + " 件，当前合计 " + (qualified + conceded + rejected) + " 件");
        }
        return new Plan(row, arrived, qualified, conceded, rejected);
    }

    /** 一次批量取这批明细对应 SKU 的补货规则（只用到 {@code inspect_required}，不逐行查）。 */
    private Map<Long, ReplenishRule> rulesOfRows(Collection<ReplenishOrderItem> rows) {
        List<Long> skuIds = rows.stream().map(ReplenishOrderItem::getSkuId)
                .filter(Objects::nonNull).distinct().toList();
        if (skuIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, ReplenishRule> map = new LinkedHashMap<>();
        for (ReplenishRule rule : ruleMapper.selectList(new LambdaQueryWrapper<ReplenishRule>()
                .in(ReplenishRule::getSkuId, skuIds))) {
            map.put(rule.getSkuId(), rule);
        }
        return map;
    }

    private Map<Long, ReplenishOrderItem> itemsOfOrder(Long orderId) {
        Map<Long, ReplenishOrderItem> map = new LinkedHashMap<>();
        for (ReplenishOrderItem item : itemMapper.selectList(new LambdaQueryWrapper<ReplenishOrderItem>()
                .eq(ReplenishOrderItem::getOrderId, orderId))) {
            map.put(item.getId(), item);
        }
        return map;
    }

    /** 提交行去重：同一明细行一次登记里只能出现一次。 */
    private static List<ReplenishRequests.ReceiptItem> normalizeLines(List<ReplenishRequests.ReceiptItem> items) {
        if (items == null || items.isEmpty()) {
            throw new BizException("请至少填写一行到货");
        }
        Set<Long> seen = new LinkedHashSet<>();
        for (ReplenishRequests.ReceiptItem item : items) {
            if (!seen.add(item.orderItemId())) {
                throw new BizException("同一补货明细行不能重复登记：" + item.orderItemId());
            }
        }
        return items;
    }

    private ReplenishOrder requireOrder(Long id) {
        ReplenishOrder order = id == null ? null : orderMapper.selectById(id);
        if (order == null) {
            throw new BizException("补货单不存在：" + id);
        }
        return order;
    }

    /** 到货单号：{@code RR + yyyyMMdd + 6 位当日序号}；撞号顺延（同补货单号做法）。 */
    private String nextReceiptNo() {
        String prefix = "RR" + LocalDate.now().format(DAY);
        long seq = receiptMapper.selectCount(new LambdaQueryWrapper<ReplenishReceipt>()
                .likeRight(ReplenishReceipt::getReceiptNo, prefix)) + 1;
        for (int i = 0; i < 5; i++) {
            String candidate = prefix + String.format("%06d", seq + i);
            long used = receiptMapper.selectCount(new LambdaQueryWrapper<ReplenishReceipt>()
                    .eq(ReplenishReceipt::getReceiptNo, candidate));
            if (used == 0) {
                return candidate;
            }
        }
        throw new BizException("到货单号生成失败，请重试");
    }

    private static String nameOf(ReplenishOrderItem item) {
        String no = item.getSkuNo();
        return "「" + (no == null || no.isBlank() ? item.getSkuName() : no) + "」";
    }

    private static void validateRemark(String remark) {
        if (remark != null && remark.trim().length() > MAX_REMARK) {
            throw new BizException("备注最多 " + MAX_REMARK + " 字");
        }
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

    /** 一条待写入的到货行（M58：实到拆成合格 / 让步 / 拒收）。 */
    private record Plan(ReplenishOrderItem row, int arrived, int qualified, int conceded, int rejected) {

        /** 真入库件数 = 合格 + 让步；拒收不入库。 */
        int received() {
            return qualified + conceded;
        }
    }
}
