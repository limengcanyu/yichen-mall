package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.replenish.dto.PayableViews;
import com.yichen.mall.replenish.dto.PaymentRequests;
import com.yichen.mall.replenish.dto.PaymentViews;
import com.yichen.mall.replenish.entity.Payment;
import com.yichen.mall.replenish.entity.PaymentAccount;
import com.yichen.mall.replenish.entity.PaymentItem;
import com.yichen.mall.replenish.mapper.PayableQueryMapper;
import com.yichen.mall.replenish.mapper.PayableRow;
import com.yichen.mall.replenish.mapper.PaymentItemMapper;
import com.yichen.mall.replenish.mapper.PaymentItemRow;
import com.yichen.mall.replenish.mapper.InvoiceNoRow;
import com.yichen.mall.replenish.mapper.PaymentMapper;
import com.yichen.mall.replenish.mapper.PaymentPairRow;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceQueryMapper;
import com.yichen.mall.replenish.mapper.ReceiptAmountRow;
import com.yichen.mall.replenish.mapper.SupplierBriefRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 付款登记与撤销（M71）。
 *
 * <p>五条硬规则：
 * <ol>
 *   <li><b>一张付款单只对一家供应商</b>：明细里的每张到货单都要属于该供应商，且未指定供应商的到货单不能付款；</li>
 *   <li><b>逐单冲销、不得超付</b>：每行金额 ≤ 该单未付额；同一到货单在同一张付款单里只能出现一次；</li>
 *   <li><b>金额待补的到货单禁止付款</b>：应付为空说明有入库行缺成本价，付多少都是猜的；</li>
 *   <li><b>总额服务端重算</b>：付款单 {@code amount = Σ 明细金额}，不信前端传的总额；</li>
 *   <li><b>撤销只置状态</b>：{@code 0 → 1} 条件更新，明细不动，已付金额随过滤自动回落；
 *       重复撤销幂等返回当前单。</li>
 * </ol>
 *
 * <p>并发：登记付款在事务内先按到货单预检、插入后再用 {@code paidOf} 二次校验，
 * 两笔同时冲同一张单时后者整单回滚报「已超出可付金额」，不引入锁表与幂等键。
 */
@Service
public class PurchasePaymentService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;
    private static final int MAX_ITEMS = 50;
    private static final int MAX_KEYWORD = 32;
    private static final int MAX_REMARK = 200;
    private static final int MAX_VOID_REASON = 100;
    private static final long DEFAULT_PAGE_SIZE = 20;

    private final PaymentMapper paymentMapper;
    private final PaymentItemMapper paymentItemMapper;
    private final PayableQueryMapper payableMapper;
    private final PaymentAccountService accountService;
    /** 结账锁定（M75）：付款日期落在已结账区间就拒；未指定账户的付款不涉及账户账，不锁。 */
    private final AccountLockGuard lockGuard;
    /** 采购发票（M79 见票付款）：只读票额，付款登记不许自己再算一套开票口径。 */
    private final PurchaseInvoiceQueryMapper invoiceMapper;
    /** 预付（M84）：只借它的余额校验/占用/归还，冲抵不改账户余额，别在这里另写一份。 */
    private final PrepaymentService prepaymentService;

    public PurchasePaymentService(PaymentMapper paymentMapper, PaymentItemMapper paymentItemMapper,
                                  PayableQueryMapper payableMapper, PaymentAccountService accountService,
                                  AccountLockGuard lockGuard, PurchaseInvoiceQueryMapper invoiceMapper,
                                  PrepaymentService prepaymentService) {
        this.paymentMapper = paymentMapper;
        this.paymentItemMapper = paymentItemMapper;
        this.payableMapper = payableMapper;
        this.accountService = accountService;
        this.lockGuard = lockGuard;
        this.invoiceMapper = invoiceMapper;
        this.prepaymentService = prepaymentService;
    }

    /** 付款记录分页：每行带冲销明细（一次 IN 取回，同 M47 订单列表带明细的做法）。 */
    public PageResult<PaymentViews.View> list(Long supplierId, String keyword, long pageNo, long pageSize) {
        String kw = normalizeKeyword(keyword);
        long pn = PageQuery.pageNo(pageNo);
        long ps = PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE);
        LambdaQueryWrapper<Payment> wrapper = new LambdaQueryWrapper<Payment>()
                .eq(supplierId != null, Payment::getSupplierId, supplierId)
                .and(kw != null, w -> w.like(Payment::getPaymentNo, kw)
                        .or().like(Payment::getSupplierName, kw))
                .orderByDesc(Payment::getPaidAt)
                .orderByDesc(Payment::getId);
        Page<Payment> page = paymentMapper.selectPage(new Page<>(pn, ps), wrapper);
        Map<Long, List<PaymentItemRow>> items = itemsOf(page.getRecords());
        List<PaymentViews.View> records = new ArrayList<>();
        for (Payment payment : page.getRecords()) {
            records.add(toView(payment, items.getOrDefault(payment.getId(), List.of())));
        }
        return PageResult.of(page.getTotal(), records);
    }

    /** 登记付款：多张到货单一次冲销（同一供应商）；见票付款时按票冲销（M80）。 */
    @Transactional(rollbackFor = Exception.class)
    public PaymentViews.CreateResult create(PaymentRequests.Create request, String operator) {
        SupplierBriefRow supplier = payableMapper.selectSupplierBrief(request.supplierId());
        if (supplier == null) {
            throw new BizException("供应商不存在，请刷新后重试");
        }
        // 账户可选：传了就必须存在且启用（停用账户只禁止新付款单，历史付款仍统计）
        PaymentAccount account = request.accountId() == null ? null
                : accountService.requireEnabled(request.accountId());
        LocalDateTime paidAt = request.paidAt();
        if (paidAt.isAfter(LocalDateTime.now())) {
            throw new BizException("付款时间不能晚于当前时间");
        }
        if (account != null) {
            lockGuard.requireOpen(account.getId(), account.getName(), paidAt.toLocalDate());
        }
        String remark = request.remark() == null ? null : request.remark().trim();
        if (remark != null && remark.isEmpty()) {
            remark = null;
        }
        if (remark != null && remark.length() > MAX_REMARK) {
            throw new BizException("备注最多 " + MAX_REMARK + " 字");
        }

        List<PaymentRequests.Item> lines = normalizeItems(request.items(), supplier.requiresInvoice());
        BigDecimal total = BigDecimal.ZERO;
        Map<Long, BigDecimal> payableOf = new LinkedHashMap<>();
        List<String> receiptNos = new ArrayList<>();
        List<Long> receiptIds = lines.stream().map(PaymentRequests.Item::receiptId).toList();
        List<Long> invoiceIds = lines.stream().map(PaymentRequests.Item::invoiceId)
                .filter(Objects::nonNull).distinct().toList();
        // 见票付款（M79/M80）：一次性取回这批票对的原料，逐行比对，不给每行多查一次
        Map<Long, BigDecimal> invoicedOf = supplier.requiresInvoice() ? invoicedOfReceipts(receiptIds) : Map.of();
        Map<String, PaymentPairRow> pairs = supplier.requiresInvoice()
                ? pairsOf(invoiceIds, receiptIds) : Map.of();
        for (PaymentRequests.Item line : lines) {
            PayableRow row = payableMapper.selectPayable(line.receiptId());
            if (row == null) {
                throw new BizException("到货单不存在或已删除：" + line.receiptId());
            }
            if (row.supplierId() == null) {
                throw new BizException("「" + row.receiptNo() + "」这张到货单没指定供应商，无法登记付款");
            }
            if (!row.supplierId().equals(supplier.id())) {
                throw new BizException("「" + row.receiptNo() + "」不属于供应商「" + supplier.name() + "」");
            }
            if (row.payableAmount() == null) {
                throw new BizException("「" + row.receiptNo() + "」有 " + nz(row.missingCostRows())
                        + " 行缺成本价，金额待补，无法登记付款");
            }
            BigDecimal paid = scale(row.paidAmount());
            BigDecimal unpaid = row.payableAmount().subtract(paid).setScale(PurchaseAmounts.MONEY_SCALE,
                    RoundingMode.HALF_UP);
            BigDecimal amount = line.amount().setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
            if (amount.signum() <= 0) {
                throw new BizException("「" + row.receiptNo() + "」本次付款金额必须大于 0");
            }
            if (amount.compareTo(unpaid) > 0) {
                throw new BizException("「" + row.receiptNo() + "」应付 " + money(row.payableAmount())
                        + " 元，已付 " + money(paid) + " 元，本次最多可付 " + money(unpaid) + " 元");
            }
            if (supplier.requiresInvoice()) {
                BigDecimal invoiced = invoicedOf.getOrDefault(row.receiptId(), BigDecimal.ZERO);
                BigDecimal cap = invoiceCapOf(row.payableAmount(), invoiced, paid);
                PaymentPairRow pair = pairs.get(pairKey(row.receiptId(), line.invoiceId()));
                if (pair == null) {
                    throw new BizException("「" + row.receiptNo() + "」上没有这张发票的开票明细，无法按票冲销");
                }
                BigDecimal pairCap = pairCapOf(pair);
                BigDecimal limit = pairCap.min(cap);
                if (amount.compareTo(limit) > 0) {
                    throw new BizException("「" + pair.invoiceNo() + "」（" + row.receiptNo() + "）票额 "
                            + money(pair.invoiceAmount()) + " 元、该票已付 " + money(pair.pairPaidAmount())
                            + " 元，本次最多可付 " + money(limit) + " 元");
                }
            }
            total = total.add(amount);
            payableOf.put(row.receiptId(), row.payableAmount());
            receiptNos.add(row.receiptNo());
        }

        // 预付冲抵（M84）：只平移挂账，不产生新的资金流出，所以付款单的现金支出 = total - prepaid
        BigDecimal prepaid = zero();
        if (request.prepaymentId() != null || request.prepaidAmount() != null) {
            if (request.prepaymentId() == null) {
                throw new BizException("请选择要冲抵的预付单");
            }
            if (request.prepaidAmount() == null || request.prepaidAmount().signum() <= 0) {
                throw new BizException("请填写冲抵金额（大于 0）");
            }
            prepaid = request.prepaidAmount().setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
            if (prepaid.compareTo(total) > 0) {
                throw new BizException("冲抵金额不能超过本次付款总额 " + money(total) + " 元");
            }
            prepaymentService.requireUsable(request.prepaymentId(), supplier.id(), prepaid);
        }

        Payment payment = new Payment();
        payment.setPaymentNo(nextPaymentNo());
        payment.setSupplierId(supplier.id());
        payment.setSupplierName(supplier.name());
        payment.setPaidAt(paidAt);
        payment.setAmount(total.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP));
        payment.setMethod(request.method());
        payment.setAccountId(account == null ? null : account.getId());
        payment.setAccountName(account == null ? null : account.getName());
        payment.setPrepaymentId(request.prepaymentId());
        payment.setPrepaidAmount(prepaid);
        payment.setRemark(remark);
        payment.setStatus(Payment.ACTIVE);
        payment.setCreatedBy(operator);
        payment.setTenantId(TenantContext.getTenantId());
        paymentMapper.insert(payment);

        if (request.prepaymentId() != null && prepaid.signum() > 0) {
            prepaymentService.applyToPayment(request.prepaymentId(), payment.getId(), payment.getPaymentNo(),
                    prepaid, paidAt);
        }

        int index = 0;
        for (PaymentRequests.Item line : lines) {
            PaymentItem item = new PaymentItem();
            item.setPaymentId(payment.getId());
            item.setReceiptId(line.receiptId());
            item.setReceiptNo(receiptNos.get(index++));
            item.setInvoiceId(line.invoiceId());
            item.setAmount(line.amount().setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP));
            item.setTenantId(TenantContext.getTenantId());
            paymentItemMapper.insert(item);
        }

        // 二次校验：并发下两笔付款同时冲同一张单（或同一张票），这里能看见对手已落库的金额；
        // 见票付款还要复核票额（对手可能把票作废了，票一撤额度就没了）
        Map<Long, BigDecimal> invoicedNow = supplier.requiresInvoice()
                ? invoicedOfReceipts(List.copyOf(payableOf.keySet()))
                : Map.of();
        Map<String, PaymentPairRow> pairsNow = supplier.requiresInvoice()
                ? pairsOf(invoiceIds, List.copyOf(payableOf.keySet())) : Map.of();
        for (Map.Entry<Long, BigDecimal> entry : payableOf.entrySet()) {
            BigDecimal paidNow = scale(payableMapper.paidOf(entry.getKey()));
            if (paidNow.compareTo(entry.getValue()) > 0) {
                throw new BizException("付款失败：有到货单已超出可付金额（可能刚被他人付款或发票已作废），请刷新后重试");
            }
            if (supplier.requiresInvoice()) {
                BigDecimal capNow = invoiceCapOf(entry.getValue(),
                        invoicedNow.getOrDefault(entry.getKey(), BigDecimal.ZERO), BigDecimal.ZERO);
                if (paidNow.compareTo(capNow) > 0) {
                    throw new BizException("付款失败：有到货单已超出可付金额（可能刚被他人付款或发票已作废），请刷新后重试");
                }
            }
        }
        for (PaymentRequests.Item line : lines) {
            if (line.invoiceId() == null) {
                continue;
            }
            PaymentPairRow pair = pairsNow.get(pairKey(line.receiptId(), line.invoiceId()));
            if (pair == null || scale(pair.pairPaidAmount()).compareTo(scale(pair.invoiceAmount())) > 0) {
                throw new BizException("付款失败：有发票已超出可付金额（可能刚被他人付款或发票已作废），请刷新后重试");
            }
        }

        return new PaymentViews.CreateResult(payment.getId(), payment.getPaymentNo(), supplier.id(),
                supplier.name(), payment.getAmount(), lines.size(), prepaid,
                payment.getAmount().subtract(prepaid).setScale(PurchaseAmounts.MONEY_SCALE,
                        RoundingMode.HALF_UP));
    }

    /** 撤销付款：{@code 0 → 1} 条件更新；重复撤销幂等返回当前单。 */
    @Transactional(rollbackFor = Exception.class)
    public PaymentViews.View voidPayment(Long id, PaymentRequests.Void request) {
        Payment existing = id == null ? null : paymentMapper.selectById(id);
        if (existing == null) {
            throw new BizException("付款单不存在，请刷新后重试");
        }
        String reason = request.reason() == null ? "" : request.reason().trim();
        if (reason.isEmpty()) {
            throw new BizException("请填写撤销原因");
        }
        if (reason.length() > MAX_VOID_REASON) {
            throw new BizException("撤销原因最多 " + MAX_VOID_REASON + " 字");
        }
        if (existing.getAccountId() != null && existing.getPaidAt() != null) {
            lockGuard.requireOpen(existing.getAccountId(), existing.getAccountName(),
                    existing.getPaidAt().toLocalDate());
        }
        int rows = paymentMapper.update(null, new LambdaUpdateWrapper<Payment>()
                .eq(Payment::getId, id)
                .eq(Payment::getStatus, Payment.ACTIVE)
                .set(Payment::getStatus, Payment.VOIDED)
                .set(Payment::getVoidedAt, LocalDateTime.now())
                .set(Payment::getVoidReason, reason));
        Payment latest = paymentMapper.selectById(id);
        if (rows == 0 && (latest == null || latest.getStatus() == null
                || latest.getStatus() != Payment.VOIDED)) {
            throw new BizException("撤销失败，请刷新后重试");
        }
        // 只有真正完成 0 → 1 的那一次归还预付占用，重复撤销幂等返回时不能再减一次
        if (rows > 0 && latest != null && latest.getPrepaymentId() != null) {
            prepaymentService.releaseFromPayment(latest.getPrepaymentId(), latest.getPrepaidAmount());
        }
        return toView(latest, paymentItemMapper.selectByPayment(id));
    }

    // ---------- 内部 ----------

    /**
     * 明细去重保序（M80 起按票对去重）。
     *
     * <p>见票付款时一行 = 「一张票 × 一张到货单」，所以同一张到货单可以有多行（不同票各一行），
     * 但同一票对只能一次；未开启见票付款时 {@code invoiceId} 必须为空（老行为完全不变）。
     */
    private static List<PaymentRequests.Item> normalizeItems(List<PaymentRequests.Item> items,
                                                              boolean requiresInvoice) {
        if (items == null || items.isEmpty()) {
            throw new BizException("请至少选择一张应付");
        }
        if (items.size() > MAX_ITEMS) {
            throw new BizException("一次最多冲销 " + MAX_ITEMS + " 张应付");
        }
        Map<String, PaymentRequests.Item> unique = new LinkedHashMap<>();
        for (PaymentRequests.Item item : items) {
            if (item == null || item.receiptId() == null) {
                throw new BizException("请选择到货单");
            }
            if (requiresInvoice && item.invoiceId() == null) {
                throw new BizException("该供应商已开启见票付款，请选择要冲销的发票");
            }
            if (!requiresInvoice && item.invoiceId() != null) {
                throw new BizException("该供应商未开启见票付款，不能按票冲销");
            }
            if (unique.putIfAbsent(pairKey(item.receiptId(), item.invoiceId()), item) != null) {
                throw new BizException(item.invoiceId() == null
                        ? "同一张到货单只能填一次：" + item.receiptId()
                        : "同一张发票在同一张到货单上只能填一次：" + item.invoiceId());
            }
        }
        return new ArrayList<>(unique.values());
    }

    /** 票对键：{@code receiptId#invoiceId}（未指定票时 invoiceId 为空，键也唯一）。 */
    private static String pairKey(Long receiptId, Long invoiceId) {
        return receiptId + "#" + invoiceId;
    }

    /** 一次 IN 取回这批票对的原料，按票对键索引（M80）。 */
    private Map<String, PaymentPairRow> pairsOf(List<Long> invoiceIds, List<Long> receiptIds) {
        Map<String, PaymentPairRow> map = new LinkedHashMap<>();
        if (invoiceIds == null || invoiceIds.isEmpty() || receiptIds == null || receiptIds.isEmpty()) {
            return map;
        }
        for (PaymentPairRow row : invoiceMapper.selectPaymentPairs(invoiceIds, receiptIds)) {
            map.put(pairKey(row.receiptId(), row.invoiceId()), row);
        }
        return map;
    }

    /** 票级剩余 = 该票在该到货单上的开票额 − 该票对已付，负数收敛为 0（M80）。 */
    static BigDecimal pairCapOf(PaymentPairRow pair) {
        BigDecimal rest = scale(pair.invoiceAmount()).subtract(scale(pair.pairPaidAmount()));
        return rest.signum() < 0 ? BigDecimal.ZERO.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP)
                : rest.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
    }

    /** 一次 IN 取回这批到货单的有效票额（不含税；M77 同一派生表，多开的票按票额记，不截断）。 */
    private Map<Long, BigDecimal> invoicedOfReceipts(List<Long> receiptIds) {
        Map<Long, BigDecimal> map = new LinkedHashMap<>();
        if (receiptIds == null || receiptIds.isEmpty()) {
            return map;
        }
        for (ReceiptAmountRow row : invoiceMapper.selectReceiptAmounts(receiptIds)) {
            map.put(row.receiptId(), row.invoicedAmount() == null ? BigDecimal.ZERO : row.invoicedAmount());
        }
        return map;
    }

    /**
     * 见票付款的可付上限（M79 唯一实现）：{@code min(应付, 已开票) − 已付}，负数收敛为 0。
     *
     * <p>多开的票（票额 &gt; 应付）不会放宽上限 —— 上限取两者较小值，付款仍然超不过应付。
     */
    static BigDecimal invoiceCapOf(BigDecimal payable, BigDecimal invoiced, BigDecimal paid) {
        BigDecimal covered = payable.min(invoiced);
        BigDecimal cap = covered.subtract(paid == null ? BigDecimal.ZERO : paid)
                .setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
        return cap.signum() < 0 ? BigDecimal.ZERO.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP) : cap;
    }

    /**
     * 一次 IN 取回本页所有付款单的冲销明细，再按付款单分组（不给每单多查一次）。
     *
     * <p>M80：明细可能挂票，票号再一个 IN 取回（票号是展示用的快照，不随发票改名变）。
     */
    private Map<Long, List<PaymentItemRow>> itemsOf(List<Payment> payments) {
        Map<Long, List<PaymentItemRow>> map = new LinkedHashMap<>();
        if (payments == null || payments.isEmpty()) {
            return map;
        }
        List<Long> ids = payments.stream().map(Payment::getId).toList();
        List<PaymentItem> items = paymentItemMapper.selectList(new LambdaQueryWrapper<PaymentItem>()
                .in(PaymentItem::getPaymentId, ids)
                .orderByAsc(PaymentItem::getId));
        Map<Long, String> invoiceNos = new LinkedHashMap<>();
        List<Long> invoiceIds = items.stream().map(PaymentItem::getInvoiceId)
                .filter(Objects::nonNull).distinct().toList();
        if (!invoiceIds.isEmpty()) {
            for (InvoiceNoRow row : invoiceMapper.selectInvoiceNos(invoiceIds)) {
                invoiceNos.put(row.id(), row.invoiceNo());
            }
        }
        for (PaymentItem item : items) {
            map.computeIfAbsent(item.getPaymentId(), key -> new ArrayList<>())
                    .add(new PaymentItemRow(item.getId(), item.getReceiptId(), item.getReceiptNo(),
                            item.getInvoiceId(),
                            item.getInvoiceId() == null ? null : invoiceNos.get(item.getInvoiceId()),
                            item.getAmount()));
        }
        return map;
    }

    private PaymentViews.View toView(Payment payment, List<PaymentItemRow> items) {
        List<PaymentViews.Line> lines = new ArrayList<>();
        for (PaymentItemRow item : items) {
            lines.add(new PaymentViews.Line(item.id(), item.receiptId(), item.receiptNo(), item.invoiceId(),
                    item.invoiceNo(), item.amount()));
        }
        int status = payment.getStatus() == null ? Payment.ACTIVE : payment.getStatus();
        return new PaymentViews.View(payment.getId(), payment.getPaymentNo(), payment.getSupplierId(),
                payment.getSupplierName(), payment.getPaidAt(), payment.getAmount(),
                payment.getMethod() == null ? Payment.METHOD_TRANSFER : payment.getMethod(),
                PayableViews.methodLabelOf(payment.getMethod() == null ? 1 : payment.getMethod()),
                payment.getAccountId(), payment.getAccountName(), payment.getPrepaymentId(),
                scale(payment.getPrepaidAmount()),
                scale(payment.getAmount()).subtract(scale(payment.getPrepaidAmount())),
                status, PaymentViews.statusLabelOf(status), payment.getRemark(), lines.size(), lines,
                payment.getVoidedAt(), payment.getVoidReason(), payment.getCreatedBy());
    }

    /** 付款单号：{@code PM + yyyyMMdd + 6 位当日序号}；撞号顺延（同到货单号做法）。 */
    private String nextPaymentNo() {
        String prefix = "PM" + LocalDate.now().format(DAY);
        long seq = paymentMapper.selectCount(new LambdaQueryWrapper<Payment>()
                .likeRight(Payment::getPaymentNo, prefix)) + 1;
        for (int i = 0; i < 5; i++) {
            String candidate = prefix + String.format("%06d", seq + i);
            long used = paymentMapper.selectCount(new LambdaQueryWrapper<Payment>()
                    .eq(Payment::getPaymentNo, candidate));
            if (used == 0) {
                return candidate;
            }
        }
        throw new BizException("付款单号生成失败，请重试");
    }

    private String normalizeKeyword(String keyword) {
        if (keyword == null) {
            return null;
        }
        String text = keyword.trim();
        if (text.isEmpty()) {
            return null;
        }
        if (text.length() > MAX_KEYWORD) {
            throw new BizException("关键词最多 " + MAX_KEYWORD + " 字");
        }
        return text;
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal scale(BigDecimal value) {
        return value == null
                ? BigDecimal.ZERO.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP)
                : value.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private static String money(BigDecimal value) {
        return scale(value).toPlainString();
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }
}
