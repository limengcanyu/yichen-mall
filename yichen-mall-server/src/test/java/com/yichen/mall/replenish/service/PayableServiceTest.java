package com.yichen.mall.replenish.service;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.dto.PayableViews;
import com.yichen.mall.replenish.mapper.PayableLineRow;
import com.yichen.mall.replenish.mapper.PayableQueryMapper;
import com.yichen.mall.replenish.mapper.PayableRow;
import com.yichen.mall.replenish.mapper.GrIrRow;
import com.yichen.mall.replenish.mapper.PayableSupplierRow;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceQueryMapper;
import com.yichen.mall.replenish.mapper.ReceiptAmountRow;
import com.yichen.mall.replenish.mapper.ReceiptInvoiceNoRow;
import com.yichen.mall.replenish.mapper.ReceiptPaymentRow;
import com.yichen.mall.replenish.mapper.SupplierCodeRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * 应付台账（M71）：未付与状态现算、逾期判定（含到期日当天不逾期）、账龄桶求和恒等于未付、
 * 供应商排行「未指定最后」、缺价行状态 4、列表与详情映射。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PayableServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 27);

    @Mock
    private PayableQueryMapper payableMapper;

    @Mock
    private PurchaseInvoiceQueryMapper invoiceMapper;

    private PayableService service;

    @BeforeEach
    void setUp() {
        service = new PayableService(payableMapper, invoiceMapper);
        when(payableMapper.selectSupplierCodes()).thenReturn(List.of(
                new SupplierCodeRow(1L, "SUP0001", "华东数码供应链"),
                new SupplierCodeRow(2L, "SUP0002", "深圳优选电子")));
    }

    // ---------- 口径 ----------

    @Test
    void unpaidIsPayableMinusPaid() {
        assertEquals(new BigDecimal("580.00"),
                PayableService.unpaidOf(new BigDecimal("1180.00"), new BigDecimal("600.00")));
        assertEquals(new BigDecimal("1180.00"),
                PayableService.unpaidOf(new BigDecimal("1180.00"), BigDecimal.ZERO));
    }

    @Test
    void unpaidIsNullWhenPayableUnknown() {
        assertNull(PayableService.unpaidOf(null, new BigDecimal("600.00")));
    }

    @Test
    void unpaidNeverNegative() {
        assertEquals(new BigDecimal("0.00"),
                PayableService.unpaidOf(new BigDecimal("100.00"), new BigDecimal("120.00")));
    }

    @Test
    void statusFollowsPayableAndPaid() {
        assertEquals(PayableViews.STATUS_PENDING_COST, PayableService.statusOf(null, BigDecimal.ZERO));
        assertEquals(PayableViews.STATUS_UNPAID,
                PayableService.statusOf(new BigDecimal("100.00"), BigDecimal.ZERO));
        assertEquals(PayableViews.STATUS_PARTIAL,
                PayableService.statusOf(new BigDecimal("100.00"), new BigDecimal("40.00")));
        assertEquals(PayableViews.STATUS_PAID,
                PayableService.statusOf(new BigDecimal("100.00"), new BigDecimal("100.00")));
        // 全拒收单应付 0：没付也算付清
        assertEquals(PayableViews.STATUS_PAID,
                PayableService.statusOf(new BigDecimal("0.00"), BigDecimal.ZERO));
    }

    @Test
    void overdueStartsTheDayAfterDueDate() {
        LocalDate due = LocalDate.of(2026, 12, 20);
        assertEquals(7, PayableService.overdueDaysOf(due, new BigDecimal("100.00"), TODAY));
        // 到期日当天不算逾期
        assertNull(PayableService.overdueDaysOf(TODAY, new BigDecimal("100.00"), TODAY));
        // 未到期
        assertNull(PayableService.overdueDaysOf(LocalDate.of(2027, 1, 5), new BigDecimal("100.00"), TODAY));
    }

    @Test
    void overdueIgnoresSettledOrUnknownAmount() {
        LocalDate due = LocalDate.of(2026, 12, 20);
        assertNull(PayableService.overdueDaysOf(due, BigDecimal.ZERO, TODAY));
        assertNull(PayableService.overdueDaysOf(due, null, TODAY));
        assertNull(PayableService.overdueDaysOf(null, new BigDecimal("100.00"), TODAY));
    }

    @Test
    void rowCarriesStatusLabelAndOverdue() {
        PayableViews.Row row = PayableService.toRow(row(1L, 1L, new BigDecimal("1180.00"),
                new BigDecimal("600.00"), LocalDate.of(2026, 12, 20), 0), TODAY,
                new PayableViews.Invoice(new BigDecimal("600.00"), "FP20261226000001", 0));
        assertEquals(PayableViews.STATUS_PARTIAL, row.status());
        assertEquals("部分已付", row.statusLabel());
        assertEquals(new BigDecimal("580.00"), row.unpaidAmount());
        assertTrue(row.overdue());
        assertEquals(7, row.overdueDays());
    }

    @Test
    void rowForPendingCostHasNullAmounts() {
        PayableViews.Row row = PayableService.toRow(row(2L, 1L, null, BigDecimal.ZERO,
                LocalDate.of(2026, 12, 1), 3), TODAY, null);
        assertEquals(PayableViews.STATUS_PENDING_COST, row.status());
        assertEquals("金额待补", row.statusLabel());
        assertNull(row.unpaidAmount());
        assertFalse(row.overdue());
        assertEquals(3, row.missingCostRows());
    }

    @Test
    void daysFallBackToNinety() {
        assertEquals(30, PayableService.normalizeDays(30));
        assertEquals(90, PayableService.normalizeDays(90));
        assertEquals(180, PayableService.normalizeDays(180));
        assertEquals(90, PayableService.normalizeDays(7));
        assertEquals(90, PayableService.normalizeDays(null));
        assertNull(PayableService.parseDays("abc"));
        assertNull(PayableService.parseDays(""));
        assertEquals(180, PayableService.parseDays(" 180 "));
    }

    @Test
    void statusParsesOnlyKnownValues() {
        assertEquals(0, PayableService.parseStatus("0"));
        assertEquals(4, PayableService.parseStatus("4"));
        assertNull(PayableService.parseStatus("3"));
        assertNull(PayableService.parseStatus("x"));
        assertNull(PayableService.parseStatus(null));
    }

    // ---------- summary ----------

    @Test
    void summaryAddsUpAndPutsUnspecifiedLast() {
        when(payableMapper.summarize(any(), any(), any(), any(), any())).thenReturn(List.of(
                supplierRow(null, null, "1200.00", "0.00", "1200.00", "1200.00", 1, 12, 1, 0,
                        "0.00", "1200.00", "0.00", "0.00", "0.00"),
                supplierRow(1L, "华东数码供应链", "2000.00", "500.00", "1500.00", "0.00", 0, null, 3, 1,
                        "1500.00", "0.00", "0.00", "0.00", "0.00")));

        PayableViews.Summary summary = service.summary("30", null, null);

        assertEquals(30, summary.days());
        assertEquals("近 30 天", summary.label());
        assertEquals(new BigDecimal("3200.00"), summary.totals().payableAmount());
        assertEquals(new BigDecimal("500.00"), summary.totals().paidAmount());
        assertEquals(new BigDecimal("2700.00"), summary.totals().unpaidAmount());
        assertEquals(new BigDecimal("1200.00"), summary.totals().overdueAmount());
        assertEquals(1, summary.totals().overdueCount());
        assertEquals(1, summary.totals().overdueSuppliers());
        assertEquals(1, summary.totals().pendingCostCount());
        assertEquals(4, summary.totals().receiptCount());

        // 未指定供应商恒定最后
        assertEquals(1L, summary.suppliers().get(0).supplierId());
        assertNull(summary.suppliers().get(1).supplierId());
        assertEquals("未指定供应商", summary.suppliers().get(1).name());
        assertEquals("SUP0001", summary.suppliers().get(0).code());
    }

    @Test
    void agingBucketsSumToUnpaid() {
        when(payableMapper.summarize(any(), any(), any(), any(), any())).thenReturn(List.of(
                supplierRow(1L, "华东数码供应链", "3000.00", "0.00", "3000.00", "300.00", 1, 45, 4, 0,
                        "1000.00", "200.00", "700.00", "800.00", "300.00")));

        PayableViews.Summary summary = service.summary("90", null, null);

        BigDecimal bucketSum = summary.aging().notDue().add(summary.aging().d0to30())
                .add(summary.aging().d31to60()).add(summary.aging().d61to90()).add(summary.aging().d90plus());
        assertEquals(summary.totals().unpaidAmount(), bucketSum);
        assertEquals(new BigDecimal("300.00"), summary.aging().d90plus());
    }

    @Test
    void summarySortsByUnpaidThenOverdue() {
        when(payableMapper.summarize(any(), any(), any(), any(), any())).thenReturn(List.of(
                supplierRow(1L, "A", "100.00", "0.00", "100.00", "100.00", 1, 5, 1, 0,
                        "0.00", "100.00", "0.00", "0.00", "0.00"),
                supplierRow(2L, "B", "900.00", "0.00", "900.00", "0.00", 0, null, 1, 0,
                        "900.00", "0.00", "0.00", "0.00", "0.00")));

        PayableViews.Summary summary = service.summary("90", null, null);

        assertEquals(2L, summary.suppliers().get(0).supplierId());
        assertEquals(1L, summary.suppliers().get(1).supplierId());
    }

    // ---------- list ----------

    @Test
    void listMapsRowsAndTotal() {
        when(payableMapper.countPayables(any(), any(), any(), any(), any())).thenReturn(2L);
        when(payableMapper.selectPayables(any(), any(), any(), any(), any(), any(), eq(20L), eq(0L)))
                .thenReturn(List.of(
                        row(1L, 1L, new BigDecimal("1180.00"), new BigDecimal("0.00"),
                                LocalDate.of(2026, 12, 31), 0),
                        row(2L, 2L, new BigDecimal("300.00"), new BigDecimal("300.00"),
                                LocalDate.of(2026, 12, 10), 0)));

        PageResult<PayableViews.Row> page = service.list("0", null, null, 1, 20);

        assertEquals(2L, page.getTotal());
        assertEquals(PayableViews.STATUS_UNPAID, page.getRecords().get(0).status());
        assertEquals(PayableViews.STATUS_PAID, page.getRecords().get(1).status());
    }

    @Test
    void listReturnsEmptyWithoutQuery() {
        when(payableMapper.countPayables(any(), any(), any(), any(), any())).thenReturn(0L);
        PageResult<PayableViews.Row> page = service.list(null, null, null, 1, 20);
        assertEquals(0L, page.getTotal());
        assertTrue(page.getRecords().isEmpty());
    }

    @Test
    void listRejectsTooLongKeyword() {
        assertThrows(BizException.class, () -> service.list(null, null, "x".repeat(33), 1, 20));
    }

    // ---------- detail ----------

    @Test
    void detailMapsLinesAndPayments() {
        when(payableMapper.selectPayable(1L)).thenReturn(row(1L, 1L, new BigDecimal("1180.00"),
                new BigDecimal("600.00"), LocalDate.of(2026, 12, 20), 0));
        when(payableMapper.selectLines(1L)).thenReturn(List.of(
                new PayableLineRow(11L, 1001L, "SP000100-0001", "极光蓝牙耳机 白", 40, 38, 2,
                        new BigDecimal("31.00"), new BigDecimal("1178.00"))));
        when(payableMapper.selectReceiptPayments(1L)).thenReturn(List.of(
                new ReceiptPaymentRow(8L, "PM20261227000001", LocalDateTime.of(2026, 12, 26, 15, 0),
                        new BigDecimal("600.00"), 1, 0, "首批", null, null, "admin")));

        PayableViews.Detail detail = service.detail(1L);

        assertEquals(1, detail.lines().size());
        assertEquals(2, detail.lines().get(0).rejectedQty());
        assertEquals(1, detail.payments().size());
        assertEquals("银行转账", detail.payments().get(0).methodLabel());
        assertEquals("有效", detail.payments().get(0).statusLabel());
    }

    @Test
    void detailRejectsMissingReceipt() {
        when(payableMapper.selectPayable(99L)).thenReturn(null);
        assertThrows(BizException.class, () -> service.detail(99L));
    }

    // ---------- 票维度（M79） ----------

    @Test
    void invoiceStatusCoversFourStates() {
        assertEquals(PayableViews.INVOICE_PENDING_COST,
                PayableViews.invoiceStatusOf(null, new BigDecimal("100.00")));
        assertEquals(PayableViews.INVOICE_NONE,
                PayableViews.invoiceStatusOf(new BigDecimal("1180.00"), BigDecimal.ZERO));
        assertEquals(PayableViews.INVOICE_PARTIAL,
                PayableViews.invoiceStatusOf(new BigDecimal("1180.00"), new BigDecimal("600.00")));
        assertEquals(PayableViews.INVOICE_FULL,
                PayableViews.invoiceStatusOf(new BigDecimal("1180.00"), new BigDecimal("1180.00")));
        // 多开也算开满
        assertEquals(PayableViews.INVOICE_FULL,
                PayableViews.invoiceStatusOf(new BigDecimal("1180.00"), new BigDecimal("2000.00")));
        // 全拒收单应付 0：没票也算开满
        assertEquals(PayableViews.INVOICE_FULL,
                PayableViews.invoiceStatusOf(BigDecimal.ZERO, BigDecimal.ZERO));
        assertEquals("部分开票", PayableViews.invoiceStatusLabelOf(PayableViews.INVOICE_PARTIAL));
    }

    @Test
    void openInvoiceIsPayableMinusInvoicedAndNeverNegative() {
        assertEquals(new BigDecimal("580.00"),
                PayableViews.openInvoiceOf(new BigDecimal("1180.00"), new BigDecimal("600.00")));
        assertEquals(new BigDecimal("0.00"),
                PayableViews.openInvoiceOf(new BigDecimal("1180.00"), new BigDecimal("2000.00")));
        assertNull(PayableViews.openInvoiceOf(null, BigDecimal.ZERO));
    }

    @Test
    void rowCarriesInvoiceColumns() {
        PayableViews.Row row = PayableService.toRow(row(1L, 1L, new BigDecimal("1180.00"),
                new BigDecimal("600.00"), LocalDate.of(2026, 12, 20), 0), TODAY,
                new PayableViews.Invoice(new BigDecimal("600.00"), "FP20261226000001", 0));

        assertEquals(new BigDecimal("600.00"), row.invoicedAmount());
        assertEquals(new BigDecimal("580.00"), row.openInvoiceAmount());
        assertEquals(PayableViews.INVOICE_PARTIAL, row.invoiceStatus());
        assertEquals("部分开票", row.invoiceStatusLabel());
        assertEquals("FP20261226000001", row.invoiceNo());
    }

    @Test
    void listDecoratesInvoicesInOneBatch() {
        when(payableMapper.countPayables(any(), any(), any(), any(), any())).thenReturn(1L);
        when(payableMapper.selectPayables(any(), any(), any(), any(), any(), any(), eq(20L), eq(0L)))
                .thenReturn(List.of(row(1L, 1L, new BigDecimal("1180.00"), BigDecimal.ZERO,
                        LocalDate.of(2026, 12, 31), 0)));
        when(invoiceMapper.selectReceiptAmounts(any())).thenReturn(List.of(
                new ReceiptAmountRow(1L, "RR20261227000001", 1L, new BigDecimal("1180.00"),
                        new BigDecimal("0.00"), 0)));
        when(invoiceMapper.selectReceiptInvoiceNos(any())).thenReturn(List.of());

        PageResult<PayableViews.Row> page = service.list(null, null, null, 1, 20);

        assertEquals(PayableViews.INVOICE_NONE, page.getRecords().get(0).invoiceStatus());
        assertEquals(new BigDecimal("1180.00"), page.getRecords().get(0).openInvoiceAmount());
        assertNull(page.getRecords().get(0).invoiceNo());
    }

    @Test
    void listCarriesLatestInvoiceNoPerReceipt() {
        when(payableMapper.countPayables(any(), any(), any(), any(), any())).thenReturn(2L);
        when(payableMapper.selectPayables(any(), any(), any(), any(), any(), any(), eq(20L), eq(0L)))
                .thenReturn(List.of(
                        row(1L, 1L, new BigDecimal("1180.00"), BigDecimal.ZERO,
                                LocalDate.of(2026, 12, 31), 0),
                        row(2L, 2L, new BigDecimal("600.00"), BigDecimal.ZERO,
                                LocalDate.of(2026, 12, 31), 0)));
        when(invoiceMapper.selectReceiptAmounts(any())).thenReturn(List.of(
                new ReceiptAmountRow(1L, "RR20261227000001", 1L, new BigDecimal("1180.00"),
                        new BigDecimal("600.00"), 0),
                new ReceiptAmountRow(2L, "RR20261227000002", 1L, new BigDecimal("600.00"),
                        new BigDecimal("0.00"), 0)));
        // 同一张到货单两张票：mapper 已按 inv.id DESC 排好，Service 取首条
        when(invoiceMapper.selectReceiptInvoiceNos(any())).thenReturn(List.of(
                new ReceiptInvoiceNoRow(1L, "FP20261227000002"),
                new ReceiptInvoiceNoRow(1L, "FP20261227000001")));

        PageResult<PayableViews.Row> page = service.list(null, null, null, 1, 20);

        assertEquals(PayableViews.INVOICE_PARTIAL, page.getRecords().get(0).invoiceStatus());
        assertEquals("FP20261227000002", page.getRecords().get(0).invoiceNo());
        assertEquals(PayableViews.INVOICE_NONE, page.getRecords().get(1).invoiceStatus());
        assertNull(page.getRecords().get(1).invoiceNo());
    }

    @Test
    void summaryCarriesGrIr() {
        when(payableMapper.summarize(any(), any(), any(), any(), any())).thenReturn(List.of(
                supplierRow(1L, "华东数码供应链", "2000.00", "0.00", "2000.00", "0.00", 0, null, 2, 0,
                        "2000.00", "0.00", "0.00", "0.00", "0.00")));
        when(invoiceMapper.selectReceiptInvoiceTotals(any(), any(), any(), any(), any())).thenReturn(
                new GrIrRow(new BigDecimal("600.00"), new BigDecimal("1400.00"), 1,
                        new BigDecimal("0.00"), 0));

        PayableViews.Summary summary = service.summary("30", null, null);

        assertEquals(new BigDecimal("2000.00"), summary.grIr().payableAmount());
        assertEquals(new BigDecimal("600.00"), summary.grIr().invoicedAmount());
        assertEquals(new BigDecimal("1400.00"), summary.grIr().openAmount());
        assertEquals(1, summary.grIr().openCount());
        assertEquals(0, summary.grIr().over30Count());
    }

    @Test
    void summaryGrIrFallsBackToZeroWhenAggregateMissing() {
        when(payableMapper.summarize(any(), any(), any(), any(), any())).thenReturn(List.of(
                supplierRow(1L, "华东数码供应链", "100.00", "0.00", "100.00", "0.00", 0, null, 1, 0,
                        "100.00", "0.00", "0.00", "0.00", "0.00")));
        when(invoiceMapper.selectReceiptInvoiceTotals(any(), any(), any(), any(), any())).thenReturn(null);

        PayableViews.Summary summary = service.summary("30", null, null);

        assertEquals(new BigDecimal("100.00"), summary.grIr().payableAmount());
        assertEquals(new BigDecimal("0.00"), summary.grIr().invoicedAmount());
        assertEquals(0, summary.grIr().openCount());
    }

    // ---------- 造数 ----------

    private static PayableRow row(Long receiptId, Long supplierId, BigDecimal payable, BigDecimal paid,
                                  LocalDate dueDate, int missing) {
        return new PayableRow(receiptId, "RR2026122700000" + receiptId, "CG2026122500000" + receiptId,
                supplierId, supplierId == null ? null : "华东数码供应链",
                LocalDateTime.of(2026, 12, 20, 10, 0), 30, dueDate, payable, paid, missing);
    }

    private static PayableSupplierRow supplierRow(Long supplierId, String name, String payable, String paid,
                                                  String unpaid, String overdue, Integer overdueCount,
                                                  Integer maxOverdueDays, Integer receiptCount,
                                                  Integer pendingCostCount, String notDue, String d0to30,
                                                  String d31to60, String d61to90, String d90plus) {
        return new PayableSupplierRow(supplierId, name, bd(payable), bd(paid), bd(unpaid), bd(overdue),
                overdueCount, maxOverdueDays, receiptCount, pendingCostCount, bd(notDue), bd(d0to30),
                bd(d31to60), bd(d61to90), bd(d90plus));
    }

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }
}
