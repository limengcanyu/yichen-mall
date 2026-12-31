package com.yichen.mall.replenish.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.replenish.dto.GrIrTraceViews;
import com.yichen.mall.replenish.mapper.GrIrTraceRow;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceQueryMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * GR/IR 差额溯源（M83）：两恒等式、五状态、四档账龄与 M79 的 over30 一致、
 * 缺价单不进合计、供应商小计「合计 = 行求和」且未指定恒最后、日期三类报错、行数闸门、
 * status 过滤与 limit 截断、CSV 12 列与缺价空串。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class GrIrTraceServiceTest {

    @Mock
    private PurchaseInvoiceQueryMapper queryMapper;

    private GrIrTraceService service;
    private CsvCodec csvCodec;

    @BeforeEach
    void setUp() {
        csvCodec = new CsvCodec();
        service = new GrIrTraceService(queryMapper, csvCodec);
    }

    // ---------- 行构造 helper ----------

    /** 一行原始数（天龄由服务按 arrivedAt 现算，这里给「N 天前」）。 */
    private static GrIrTraceRow row(long id, Long supplierId, String supplierName, String payable,
                                    String invoiced, int ageDays, int invoiceCount, String red, int missing) {
        return new GrIrTraceRow(id, "RR" + id, LocalDateTime.now().minusDays(ageDays).withNano(0), supplierId,
                supplierName, payable == null ? null : new BigDecimal(payable), new BigDecimal(invoiced),
                new BigDecimal(red), invoiceCount, missing);
    }

    private void mockRows(List<GrIrTraceRow> rows) {
        when(queryMapper.selectGrIrRows(any(), any(), any(), any())).thenReturn(rows);
    }

    // ---------- 金额恒等式 ----------

    @Test
    void openPlusCoveredEqualsPayableAndInvoiced() {
        BigDecimal[][] cases = {
                {new BigDecimal("100.00"), new BigDecimal("40.00")},
                {new BigDecimal("100.00"), new BigDecimal("100.00")},
                {new BigDecimal("100.00"), new BigDecimal("140.00")},
                {new BigDecimal("0.00"), new BigDecimal("0.00")},
                {new BigDecimal("100.00"), new BigDecimal("0.00")},
        };
        for (BigDecimal[] item : cases) {
            BigDecimal payable = item[0];
            BigDecimal invoiced = item[1];
            BigDecimal covered = GrIrTraceViews.coveredOf(payable, invoiced);
            BigDecimal open = GrIrTraceViews.openOf(payable, invoiced);
            BigDecimal over = GrIrTraceViews.overOf(payable, invoiced);
            assertEquals(0, payable.compareTo(covered.add(open)), "payable = covered + open / " + payable + "/" + invoiced);
            assertEquals(0, invoiced.compareTo(covered.add(over)), "invoiced = covered + over / " + payable + "/" + invoiced);
        }
    }

    @Test
    void pendingCostReturnsNullAmounts() {
        assertNull(GrIrTraceViews.openOf(null, new BigDecimal("10.00")));
        assertNull(GrIrTraceViews.overOf(null, new BigDecimal("10.00")));
        assertNull(GrIrTraceViews.coveredOf(null, new BigDecimal("10.00")));
    }

    // ---------- 状态 ----------

    @Test
    void statusCoversFiveCases() {
        assertEquals(GrIrTraceViews.STATUS_UNINVOICED,
                GrIrTraceViews.statusOf(new BigDecimal("100.00"), BigDecimal.ZERO, 0));
        assertEquals(GrIrTraceViews.STATUS_PARTIAL,
                GrIrTraceViews.statusOf(new BigDecimal("100.00"), new BigDecimal("40.00"), 0));
        assertEquals(GrIrTraceViews.STATUS_FULL,
                GrIrTraceViews.statusOf(new BigDecimal("100.00"), new BigDecimal("100.00"), 0));
        assertEquals(GrIrTraceViews.STATUS_OVER,
                GrIrTraceViews.statusOf(new BigDecimal("100.00"), new BigDecimal("120.00"), 0));
        assertEquals(GrIrTraceViews.STATUS_PENDING_COST,
                GrIrTraceViews.statusOf(null, BigDecimal.ZERO, 1));
    }

    @Test
    void missingCostWinsOverEverything() {
        assertEquals(GrIrTraceViews.STATUS_PENDING_COST,
                GrIrTraceViews.statusOf(new BigDecimal("100.00"), new BigDecimal("100.00"), 2));
        assertEquals("金额待补", GrIrTraceViews.statusLabelOf(GrIrTraceViews.STATUS_PENDING_COST));
    }

    @Test
    void zeroPayableCountsAsFull() {
        assertEquals(GrIrTraceViews.STATUS_FULL,
                GrIrTraceViews.statusOf(BigDecimal.ZERO, BigDecimal.ZERO, 0));
    }

    @Test
    void statusLabelsAreAllDistinct() {
        List<String> labels = new ArrayList<>();
        for (int i = 0; i <= 4; i++) {
            labels.add(GrIrTraceViews.statusLabelOf(i));
        }
        assertEquals(List.of("未开票", "部分开票", "已开满", "超开票", "金额待补"), labels);
    }

    // ---------- 账龄 ----------

    @Test
    void ageDaysClampsNegativeToZero() {
        LocalDate today = LocalDate.of(2026, 12, 31);
        assertEquals(0, GrIrTraceViews.ageDaysOf(today.plusDays(1).atStartOfDay(), today));
        assertEquals(0, GrIrTraceViews.ageDaysOf(today.atStartOfDay(), today));
        assertEquals(31, GrIrTraceViews.ageDaysOf(today.minusDays(31).atStartOfDay(), today));
    }

    @Test
    void agingBucketsAndOver30MatchM79() {
        mockRows(List.of(
                row(1, 1L, "甲", "100.00", "0.00", 10, 0, "0.00", 0),
                row(2, 1L, "甲", "200.00", "0.00", 45, 0, "0.00", 0),
                row(3, 1L, "甲", "300.00", "0.00", 75, 0, "0.00", 0),
                row(4, 1L, "甲", "400.00", "0.00", 120, 0, "0.00", 0),
                row(5, 1L, "甲", "500.00", "200.00", 120, 1, "0.00", 0)));
        GrIrTraceViews.Summary summary = service.summary(null, null, null, null);
        GrIrTraceViews.Aging aging = summary.aging();
        assertEquals(0, new BigDecimal("100.00").compareTo(aging.d0to30()));
        assertEquals(0, new BigDecimal("200.00").compareTo(aging.d31to60()));
        assertEquals(0, new BigDecimal("300.00").compareTo(aging.d61to90()));
        assertEquals(0, new BigDecimal("700.00").compareTo(aging.d90plus()));
        assertEquals(0, summary.openAmount().compareTo(aging.d0to30().add(aging.d31to60())
                .add(aging.d61to90()).add(aging.d90plus())));
        assertEquals(0, aging.over30().compareTo(aging.d31to60().add(aging.d61to90()).add(aging.d90plus())));
    }

    @Test
    void fullPaidRowsDoNotEnterAging() {
        mockRows(List.of(row(1, 1L, "甲", "100.00", "100.00", 100, 1, "0.00", 0)));
        GrIrTraceViews.Aging aging = service.summary(null, null, null, null).aging();
        assertEquals(0, BigDecimal.ZERO.compareTo(aging.d0to30().add(aging.d31to60())
                .add(aging.d61to90()).add(aging.d90plus())));
    }

    // ---------- 汇总 = 行求和 ----------

    @Test
    void summaryEqualsRowSumsAndCountsStatuses() {
        mockRows(List.of(
                row(1, 1L, "甲", "100.00", "0.00", 5, 0, "0.00", 0),
                row(2, 2L, "乙", "200.00", "80.00", 40, 1, "20.00", 0),
                row(3, 2L, "乙", "300.00", "300.00", 60, 1, "0.00", 0),
                row(4, null, "没有", "400.00", "450.00", 70, 2, "0.00", 0),
                row(5, 3L, "丙", null, "0.00", 90, 0, "0.00", 1)));
        GrIrTraceViews.Summary summary = service.summary(null, null, null, null);
        assertEquals(5, summary.receiptCount());
        assertEquals(1, summary.openCount());
        assertEquals(1, summary.partialCount());
        assertEquals(1, summary.fullCount());
        assertEquals(1, summary.overCount());
        assertEquals(1, summary.pendingCostCount());
        // 缺价单不进金额：应付 1000 / 净开票 830 / 覆盖 780（min 逐行）/ 未开 220 / 超开 50
        assertEquals(0, new BigDecimal("1000.00").compareTo(summary.payableAmount()));
        assertEquals(0, new BigDecimal("830.00").compareTo(summary.invoicedAmount()));
        assertEquals(0, new BigDecimal("780.00").compareTo(summary.coveredAmount()));
        assertEquals(0, new BigDecimal("220.00").compareTo(summary.openAmount()));
        assertEquals(0, new BigDecimal("50.00").compareTo(summary.overAmount()));
        // 两恒等式
        assertEquals(0, summary.payableAmount().compareTo(summary.coveredAmount().add(summary.openAmount())));
        assertEquals(0, summary.invoicedAmount().compareTo(summary.coveredAmount().add(summary.overAmount())));
        // 供应商小计 = 行求和
        BigDecimal openSum = summary.suppliers().stream().map(GrIrTraceViews.SupplierLine::openAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, summary.openAmount().compareTo(openSum));
        assertEquals(4, summary.suppliers().size());
    }

    @Test
    void supplierLinesSortByOpenThenOverThenCountAndUnassignedLast() {
        mockRows(List.of(
                row(1, 5L, "戊", "100.00", "0.00", 5, 0, "0.00", 0),
                row(2, 1L, "甲", "500.00", "0.00", 40, 0, "0.00", 0),
                row(3, null, "没有", "900.00", "0.00", 70, 0, "0.00", 0),
                row(4, 2L, "乙", "100.00", "150.00", 20, 1, "0.00", 0)));
        List<GrIrTraceViews.SupplierLine> lines = service.summary(null, null, null, null).suppliers();
        assertEquals(1L, lines.get(0).supplierId(), "未开票最多的排最前");
        assertEquals(5L, lines.get(1).supplierId());
        assertEquals(2L, lines.get(2).supplierId());
        assertNull(lines.get(3).supplierId(), "未指定恒最后");
        assertEquals("未指定供应商", lines.get(3).name());
    }

    @Test
    void supplierOver30OnlyCountsOpenOver30Days() {
        mockRows(List.of(
                row(1, 1L, "甲", "100.00", "0.00", 40, 0, "0.00", 0),
                row(2, 1L, "甲", "100.00", "100.00", 40, 1, "0.00", 0)));
        GrIrTraceViews.SupplierLine line = service.summary(null, null, null, null).suppliers().get(0);
        assertEquals(0, new BigDecimal("100.00").compareTo(line.over30Amount()));
    }

    // ---------- 筛选、区间、解析 ----------

    @Test
    void keywordTooLongRejected() {
        BizException e = assertThrows(BizException.class,
                () -> service.summary(null, null, null, "x".repeat(33)));
        assertEquals("关键词最长 32 个字符", e.getMessage());
        verify(queryMapper, never()).selectGrIrRows(any(), any(), any(), any());
    }

    @Test
    void badDateFormatRejected() {
        BizException e = assertThrows(BizException.class, () -> service.summary(null, "2026/12/01", null, null));
        assertEquals("日期格式不正确", e.getMessage());
    }

    @Test
    void reversedRangeRejected() {
        BizException e = assertThrows(BizException.class,
                () -> service.summary(null, "2026-12-31", "2026-12-01", null));
        assertEquals("起始日期不能晚于结束日期", e.getMessage());
    }

    @Test
    void rangeIsHalfOpenAndToDayIncluded() {
        mockRows(List.of());
        service.summary(null, "2026-12-01", "2026-12-31", " RR ");
        ArgumentCaptor<LocalDateTime> from = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> to = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<String> kw = ArgumentCaptor.forClass(String.class);
        verify(queryMapper).selectGrIrRows(from.capture(), to.capture(), isNull(), kw.capture());
        assertEquals(LocalDateTime.of(2026, 12, 1, 0, 0), from.getValue());
        assertEquals(LocalDateTime.of(2027, 1, 1, 0, 0), to.getValue());
        assertEquals("RR", kw.getValue());
    }

    @Test
    void nullRangeUsesWideBounds() {
        mockRows(List.of());
        service.summary(null, null, null, null);
        ArgumentCaptor<LocalDateTime> from = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> to = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(queryMapper).selectGrIrRows(from.capture(), to.capture(), isNull(), isNull());
        assertEquals(1970, from.getValue().getYear());
        assertEquals(9999, to.getValue().getYear());
    }

    @Test
    void tooManyRowsRejected() {
        List<GrIrTraceRow> rows = new ArrayList<>();
        for (int i = 0; i < GrIrTraceService.MAX_ROWS + 1; i++) {
            rows.add(row(i + 1, 1L, "甲", "1.00", "0.00", 1, 0, "0.00", 0));
        }
        mockRows(rows);
        BizException e = assertThrows(BizException.class, () -> service.summary(null, null, null, null));
        assertEquals("到货单过多，请收窄区间或指定供应商", e.getMessage());
    }

    @Test
    void supplierIdZeroPassedThrough() {
        mockRows(List.of());
        service.summary(0L, null, null, null);
        verify(queryMapper).selectGrIrRows(any(), any(), org.mockito.ArgumentMatchers.eq(0L), any());
    }

    // ---------- 明细 ----------

    @Test
    void rowsFilterByStatusThenLimit() {
        mockRows(List.of(
                row(1, 1L, "甲", "100.00", "0.00", 5, 0, "0.00", 0),
                row(2, 1L, "甲", "100.00", "40.00", 6, 1, "0.00", 0),
                row(3, 1L, "甲", "100.00", "0.00", 7, 0, "0.00", 0)));
        GrIrTraceViews.Rows rows = service.rows(null, GrIrTraceViews.STATUS_UNINVOICED, null, null, null, 1);
        assertEquals(1, rows.rows().size());
        assertEquals(2, rows.total());
        assertTrue(rows.truncated());
        assertEquals(1L, rows.rows().get(0).receiptId());
    }

    @Test
    void unknownStatusMeansNoFilter() {
        mockRows(List.of(
                row(1, 1L, "甲", "100.00", "0.00", 5, 0, "0.00", 0),
                row(2, 1L, "甲", "100.00", "40.00", 6, 1, "0.00", 0)));
        GrIrTraceViews.Rows rows = service.rows(null, 99, null, null, null, null);
        assertEquals(2, rows.rows().size());
        assertFalse(rows.truncated());
    }

    @Test
    void limitAboveMaxClamped() {
        mockRows(List.of(row(1, 1L, "甲", "100.00", "0.00", 5, 0, "0.00", 0)));
        GrIrTraceViews.Rows rows = service.rows(null, null, null, null, null, 99999);
        assertEquals(1, rows.rows().size());
    }

    @Test
    void zeroPayableRowCountsAsFullAndAddsNoOpen() {
        mockRows(List.of(row(1, 1L, "甲", "0.00", "0.00", 5, 0, "0.00", 0)));
        GrIrTraceViews.Summary summary = service.summary(null, null, null, null);
        assertEquals(1, summary.receiptCount());
        assertEquals(1, summary.fullCount());
        assertEquals(0, BigDecimal.ZERO.compareTo(summary.openAmount()));
    }

    // ---------- 导出 ----------

    @Test
    void exportHas12ColumnsAndBlankMoneyForPendingCost() {
        mockRows(List.of(
                row(1, 1L, "甲", "100.00", "40.00", 35, 1, "12.00", 0),
                row(2, 1L, "甲", null, "0.00", 3, 0, "0.00", 1)));
        byte[] bytes = service.export(null, null, null, null, null);
        String csv = new String(bytes, StandardCharsets.UTF_8);
        assertTrue(csv.startsWith(CsvCodec.BOM));
        String[] lines = csv.substring(CsvCodec.BOM.length()).split("\r?\n");
        assertEquals("receiptNo,arrivedAt,supplierName,payableAmount,invoicedAmount,openAmount,overAmount,"
                + "invoiceCount,redAmount,ageDays,status,statusLabel", lines[0]);
        assertEquals(3, lines.length);
        assertTrue(lines[1].contains("100.00"));
        assertTrue(lines[1].endsWith(",1,12.00,35,1,部分开票"));
        // 缺价单：三金额 + 已红冲都是空串
        assertTrue(lines[2].contains(",甲,,,,,0,0.00,3,4,金额待补"));
    }

    @Test
    void exportRespectsStatusFilter() {
        mockRows(List.of(
                row(1, 1L, "甲", "100.00", "0.00", 5, 0, "0.00", 0),
                row(2, 1L, "甲", "100.00", "100.00", 6, 1, "0.00", 0)));
        String csv = new String(service.export(null, GrIrTraceViews.STATUS_FULL, null, null, null),
                StandardCharsets.UTF_8);
        String[] lines = csv.substring(CsvCodec.BOM.length()).split("\r?\n");
        assertEquals(2, lines.length);
        assertTrue(lines[1].contains("RR2"));
    }
}
