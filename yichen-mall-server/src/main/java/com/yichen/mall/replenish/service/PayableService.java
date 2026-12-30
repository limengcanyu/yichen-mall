package com.yichen.mall.replenish.service;

import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.dto.PayableViews;
import com.yichen.mall.replenish.mapper.PayableLineRow;
import com.yichen.mall.replenish.mapper.GrIrRow;
import com.yichen.mall.replenish.mapper.PayableQueryMapper;
import com.yichen.mall.replenish.mapper.PayableRow;
import com.yichen.mall.replenish.mapper.PayableSupplierRow;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceQueryMapper;
import com.yichen.mall.replenish.mapper.ReceiptAmountRow;
import com.yichen.mall.replenish.mapper.ReceiptInvoiceNoRow;
import com.yichen.mall.replenish.mapper.ReceiptUnpaidInvoiceRow;
import com.yichen.mall.replenish.mapper.ReceiptPaymentRow;
import com.yichen.mall.replenish.mapper.SupplierCodeRow;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 应付台账（M71）：<b>纯读</b>，一条应付 = 一张到货单。
 *
 * <p>口径全部在这里，SQL 只取数：
 * <ol>
 *   <li>未付 = 应付 − 已付（应付为空即「金额待补」，未付也为空）；</li>
 *   <li>状态：金额待补 → 4；已付 0 → 0；未付 &gt; 0 → 1；否则 → 2；</li>
 *   <li>逾期 = 今天 &gt; 到期日 且未付 &gt; 0，{@code overdueDays = 今天 − 到期日}；</li>
 *   <li>账龄 5 桶只统计未付金额，合计恒等于未付合计；</li>
 *   <li>供应商排行「未指定」恒定排最后（与 M60/M69/M70 一致），合计由行 Java 累加。</li>
 * </ol>
 *
 * <p>金额与 M61 同源：{@code PayableQueryMapper} 用与 {@code SupplierReconcileQueryMapper} 同款
 * {@code SUM(qty * cost_price)}，缺价行不计、一行缺价则整单为空（不给部分和）。
 */
@Service
public class PayableService {

    /** summary 支持的窗口（天）。 */
    public static final Set<Integer> DAYS = Set.of(30, 90, 180);
    public static final int DEFAULT_DAYS = 90;

    /** 未指定供应商的显示名（与 M60/M69/M70 一致）。 */
    public static final String UNSPECIFIED = "未指定供应商";

    private static final int MAX_KEYWORD = 32;
    private static final long DEFAULT_PAGE_SIZE = 20;

    private final PayableQueryMapper payableMapper;
    private final PurchaseInvoiceQueryMapper invoiceMapper;

    public PayableService(PayableQueryMapper payableMapper, PurchaseInvoiceQueryMapper invoiceMapper) {
        this.payableMapper = payableMapper;
        this.invoiceMapper = invoiceMapper;
    }

    /** 应付汇总：KPI + 账龄 5 桶 + 供应商排行（窗口按到货时间，左闭右开）。 */
    public PayableViews.Summary summary(String rawDays, Long supplierId, String keyword) {
        int days = normalizeDays(parseDays(rawDays));
        String kw = normalizeKeyword(keyword);
        LocalDate today = LocalDate.now();
        LocalDate end = today;
        LocalDate start = end.minusDays(days - 1L);

        List<PayableSupplierRow> rows = payableMapper.summarize(startOf(start), endOf(end), supplierId, kw, today);
        Map<Long, String> codes = supplierCodes();

        BigDecimal payableAmount = BigDecimal.ZERO;
        BigDecimal paidAmount = BigDecimal.ZERO;
        BigDecimal unpaidAmount = BigDecimal.ZERO;
        BigDecimal overdueAmount = BigDecimal.ZERO;
        BigDecimal notDue = BigDecimal.ZERO;
        BigDecimal d0to30 = BigDecimal.ZERO;
        BigDecimal d31to60 = BigDecimal.ZERO;
        BigDecimal d61to90 = BigDecimal.ZERO;
        BigDecimal d90plus = BigDecimal.ZERO;
        int overdueCount = 0;
        int overdueSuppliers = 0;
        int pendingCostCount = 0;
        int receiptCount = 0;
        List<PayableViews.SupplierLine> lines = new ArrayList<>();
        for (PayableSupplierRow row : rows) {
            payableAmount = payableAmount.add(nz(row.payableAmount()));
            paidAmount = paidAmount.add(nz(row.paidAmount()));
            unpaidAmount = unpaidAmount.add(nz(row.unpaidAmount()));
            overdueAmount = overdueAmount.add(nz(row.overdueAmount()));
            notDue = notDue.add(nz(row.notDue()));
            d0to30 = d0to30.add(nz(row.d0to30()));
            d31to60 = d31to60.add(nz(row.d31to60()));
            d61to90 = d61to90.add(nz(row.d61to90()));
            d90plus = d90plus.add(nz(row.d90plus()));
            overdueCount += nz(row.overdueCount());
            if (nz(row.overdueAmount()).signum() > 0) {
                overdueSuppliers++;
            }
            pendingCostCount += nz(row.pendingCostCount());
            receiptCount += nz(row.receiptCount());
            lines.add(new PayableViews.SupplierLine(row.supplierId(),
                    row.supplierId() == null ? null : codes.get(row.supplierId()),
                    row.supplierId() == null ? UNSPECIFIED : row.supplierName(),
                    scale(row.payableAmount()), scale(row.paidAmount()), scale(row.unpaidAmount()),
                    scale(row.overdueAmount()), nz(row.overdueCount()), row.maxOverdueDays(),
                    nz(row.receiptCount()), nz(row.pendingCostCount())));
        }
        lines.sort(Comparator
                .comparing((PayableViews.SupplierLine line) -> line.supplierId() == null)
                .thenComparing(PayableViews.SupplierLine::unpaidAmount, Comparator.reverseOrder())
                .thenComparing(PayableViews.SupplierLine::overdueAmount, Comparator.reverseOrder())
                .thenComparing(line -> line.supplierId() == null ? Long.MAX_VALUE : line.supplierId()));

        PayableViews.Totals totals = new PayableViews.Totals(scale(payableAmount), scale(paidAmount),
                scale(unpaidAmount), scale(overdueAmount), overdueCount, overdueSuppliers, pendingCostCount,
                receiptCount);
        PayableViews.Aging aging = new PayableViews.Aging(scale(notDue), scale(d0to30), scale(d31to60),
                scale(d61to90), scale(d90plus));
        return new PayableViews.Summary(days, label(days), start, end, totals, aging, grIrOf(start, end, supplierId, kw, payableAmount),
                lines);
    }

    /**
     * 应付列表（到货单粒度，逾期在前）。
     *
     * <p><b>列表不设时间窗口</b>：台账要能看见「三个季度前到货、一直没付」的单，
     * 按 90 天截断会让最早最该催的账消失。summary 的「近 N 天」只管 KPI，两端口径不同是有意的。
     */
    public PageResult<PayableViews.Row> list(String rawStatus, Long supplierId, String keyword,
                                             long pageNo, long pageSize) {
        String kw = normalizeKeyword(keyword);
        Integer status = parseStatus(rawStatus);
        LocalDate today = LocalDate.now();
        long pn = PageQuery.pageNo(pageNo);
        long ps = PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE);
        long offset = (pn - 1) * ps;

        long total = payableMapper.countPayables(startOf(ALL_FROM_DATE), endOf(today), supplierId, status, kw);
        if (total == 0) {
            return PageResult.empty();
        }
        List<PayableRow> rows = payableMapper.selectPayables(startOf(ALL_FROM_DATE), endOf(today),
                supplierId, status, kw, today, ps, offset);
        Map<Long, PayableViews.Invoice> invoices = invoicesOf(rows.stream().map(PayableRow::receiptId).toList());
        List<PayableViews.Row> records = new ArrayList<>();
        for (PayableRow row : rows) {
            records.add(toRow(row, today, invoices.get(row.receiptId())));
        }
        return PageResult.of(total, records);
    }

    /** 应付详情：单据头 + 到货明细行 + 付款记录（含已撤销）。 */
    public PayableViews.Detail detail(Long receiptId) {
        PayableRow row = receiptId == null ? null : payableMapper.selectPayable(receiptId);
        if (row == null) {
            throw new BizException("到货单不存在或已删除");
        }
        List<PayableViews.Line> lines = new ArrayList<>();
        for (PayableLineRow line : payableMapper.selectLines(receiptId)) {
            lines.add(new PayableViews.Line(line.itemId(), line.skuId(), line.skuNo(), line.skuName(),
                    nz(line.arrivedQty()), nz(line.receivedQty()), nz(line.rejectedQty()),
                    line.unitPrice(), line.lineAmount()));
        }
        List<PayableViews.PaymentRef> payments = new ArrayList<>();
        for (ReceiptPaymentRow item : payableMapper.selectReceiptPayments(receiptId)) {
            payments.add(new PayableViews.PaymentRef(item.paymentId(), item.paymentNo(), item.paidAt(),
                    item.amount(), nz(item.method()), PayableViews.methodLabelOf(nz(item.method())),
                    nz(item.status()), item.status() != null && item.status() == 1 ? "已撤销" : "有效",
                    item.remark(), item.voidedAt(), item.voidReason(), item.createdBy()));
        }
        return new PayableViews.Detail(toRow(row, LocalDate.now(), invoicesOf(List.of(row.receiptId())).get(row.receiptId())),
                lines, payments);
    }

    // ---------- 口径（static，便于单测） ----------

    /** 一条应付视图行 → 列表行（状态 / 未付 / 逾期在这里现算）。 */
    static PayableViews.Row toRow(PayableRow row, LocalDate today, PayableViews.Invoice invoice) {
        BigDecimal payable = row.payableAmount();
        BigDecimal paid = scale(row.paidAmount());
        BigDecimal unpaid = unpaidOf(payable, paid);
        int status = statusOf(payable, paid);
        Integer overdueDays = overdueDaysOf(row.dueDate(), unpaid, today);
        BigDecimal invoiced = invoice == null ? null : scale(invoice.invoicedAmount());
        int invoiceStatus = PayableViews.invoiceStatusOf(payable, invoiced);
        return new PayableViews.Row(row.receiptId(), row.receiptNo(), row.replenishNo(), row.supplierId(),
                row.supplierName(), row.arrivedAt(), nz(row.paymentDays()), row.dueDate(), payable, paid, unpaid,
                overdueDays != null, overdueDays, status, PayableViews.statusLabelOf(status),
                nz(row.missingCostRows()), invoiced, PayableViews.openInvoiceOf(payable, invoiced),
                invoiceStatus, PayableViews.invoiceStatusLabelOf(invoiceStatus),
                invoice == null ? null : invoice.invoiceNo(),
                invoice == null ? 0 : invoice.unpaidInvoiceCount());
    }

    /** 一次 IN 取回本页每张到货单的票额与最近票号（不给每行多查一次）。 */
    private Map<Long, PayableViews.Invoice> invoicesOf(List<Long> receiptIds) {
        Map<Long, PayableViews.Invoice> map = new LinkedHashMap<>();
        if (receiptIds == null || receiptIds.isEmpty()) {
            return map;
        }
        for (ReceiptAmountRow row : invoiceMapper.selectReceiptAmounts(receiptIds)) {
            map.put(row.receiptId(), new PayableViews.Invoice(row.invoicedAmount(), null, 0));
        }
        for (ReceiptInvoiceNoRow row : invoiceMapper.selectReceiptInvoiceNos(receiptIds)) {
            PayableViews.Invoice current = map.get(row.receiptId());
            if (current != null && current.invoiceNo() == null) {
                map.put(row.receiptId(), new PayableViews.Invoice(current.invoicedAmount(), row.invoiceNo(),
                        current.unpaidInvoiceCount()));
            }
        }
        // 未付清票数（M80）：第三个 IN，同一次装配解决台账「发票」列的两个数字
        for (ReceiptUnpaidInvoiceRow row : invoiceMapper.selectUnpaidInvoiceCounts(receiptIds)) {
            PayableViews.Invoice current = map.get(row.receiptId());
            if (current != null) {
                map.put(row.receiptId(), new PayableViews.Invoice(current.invoicedAmount(), current.invoiceNo(),
                        row.unpaidCount()));
            }
        }
        return map;
    }

    /** 票维度窗口汇总：应付合计取 totals（同一口径），其余取发票聚合。 */
    private PayableViews.GrIr grIrOf(LocalDate start, LocalDate end, Long supplierId, String keyword,
                                     BigDecimal payableAmount) {
        GrIrRow row = invoiceMapper.selectReceiptInvoiceTotals(startOf(start), endOf(end), supplierId, keyword,
                startOf(LocalDate.now().minusDays(30)));
        if (row == null) {
            return new PayableViews.GrIr(scale(payableAmount), BigDecimal.ZERO.setScale(PurchaseAmounts.MONEY_SCALE,
                    RoundingMode.HALF_UP), BigDecimal.ZERO.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP),
                    0, BigDecimal.ZERO.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP), 0);
        }
        return new PayableViews.GrIr(scale(payableAmount), scale(row.invoicedAmount()), scale(row.openAmount()),
                nz(row.openCount()), scale(row.over30Amount()), nz(row.over30Count()));
    }

    /** 未付 = 应付 − 已付；金额待补（应付为空）时未付也为空。负数按 0 收敛（只可能在脏数据上出现）。 */
    static BigDecimal unpaidOf(BigDecimal payable, BigDecimal paid) {
        if (payable == null) {
            return null;
        }
        BigDecimal unpaid = payable.subtract(nz(paid));
        return unpaid.signum() < 0 ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP) : unpaid;
    }

    /** 状态：金额待补 → 4；0 元应付（全拒收）→ 2；一分没付 → 0；没付完 → 1；付完 → 2。 */
    static int statusOf(BigDecimal payable, BigDecimal paid) {
        if (payable == null) {
            return PayableViews.STATUS_PENDING_COST;
        }
        if (payable.signum() == 0) {
            return PayableViews.STATUS_PAID;
        }
        BigDecimal paidValue = nz(paid);
        if (paidValue.signum() <= 0) {
            return PayableViews.STATUS_UNPAID;
        }
        return paidValue.compareTo(payable) < 0 ? PayableViews.STATUS_PARTIAL : PayableViews.STATUS_PAID;
    }

    /** 逾期天数；未逾期（未付 ≤ 0 或今天 ≤ 到期日）返回 null。等于到期日当天不算逾期。 */
    static Integer overdueDaysOf(LocalDate dueDate, BigDecimal unpaid, LocalDate today) {
        if (dueDate == null || unpaid == null || unpaid.signum() <= 0 || !today.isAfter(dueDate)) {
            return null;
        }
        return (int) (today.toEpochDay() - dueDate.toEpochDay());
    }

    static Integer parseDays(String raw) {
        return parseInt(raw);
    }

    static int normalizeDays(Integer days) {
        return days != null && DAYS.contains(days) ? days : DEFAULT_DAYS;
    }

    static String label(int days) {
        return "近 " + days + " 天";
    }

    /** 状态入参：只认 0/1/2/4，其余（含空、非数字）一律「全部」。 */
    static Integer parseStatus(String raw) {
        Integer value = parseInt(raw);
        if (value == null) {
            return null;
        }
        return switch (value) {
            case PayableViews.STATUS_UNPAID, PayableViews.STATUS_PARTIAL, PayableViews.STATUS_PAID,
                 PayableViews.STATUS_PENDING_COST -> value;
            default -> null;
        };
    }

    private static Integer parseInt(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return Integer.valueOf(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 列表的全量起算时间（MySQL 的 DATETIME 下限；台账不设窗口）。 */
    static final LocalDate ALL_FROM_DATE = LocalDate.of(1970, 1, 1);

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

    private Map<Long, String> supplierCodes() {
        Map<Long, String> codes = new HashMap<>();
        for (SupplierCodeRow row : payableMapper.selectSupplierCodes()) {
            codes.put(row.id(), row.code());
        }
        return codes;
    }

    private static LocalDateTime startOf(LocalDate date) {
        return date.atStartOfDay();
    }

    private static LocalDateTime endOf(LocalDate date) {
        return date.plusDays(1).atStartOfDay();
    }

    private static BigDecimal scale(BigDecimal value) {
        return value == null ? null : value.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }
}
