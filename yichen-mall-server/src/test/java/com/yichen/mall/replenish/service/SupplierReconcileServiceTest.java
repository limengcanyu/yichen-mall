package com.yichen.mall.replenish.service;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.replenish.dto.SupplierReconcileViews;
import com.yichen.mall.replenish.mapper.SupplierCodeRow;
import com.yichen.mall.replenish.mapper.SupplierReconcileDetailRow;
import com.yichen.mall.replenish.mapper.SupplierReconcileQueryMapper;
import com.yichen.mall.replenish.mapper.SupplierReconcileRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 供应商对账（M60）：时间窗三类拒绝、关键词与 SKU 归一、供应商存在性、待退现算与合计求和、
 * 排序与未指定分组、明细分页边界、导出护栏与 CSV 内容。
 *
 * <p>本版纯读：所有断言都在「查询参数是否正确」与「返回结构是否正确」上，不涉及任何写库。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SupplierReconcileServiceTest {

    private static final LocalDate FROM = LocalDate.of(2026, 12, 1);
    private static final LocalDate TO = LocalDate.of(2026, 12, 31);

    @Mock
    private SupplierReconcileQueryMapper queryMapper;

    private SupplierReconcileService service;

    @BeforeEach
    void setUp() {
        service = new SupplierReconcileService(queryMapper, new CsvCodec());
        when(queryMapper.countSupplier(anyLong())).thenReturn(1L);
        when(queryMapper.summarize(any(), any(), any(), any())).thenReturn(List.of());
        when(queryMapper.countDetails(any(), any(), any(), any(), any())).thenReturn(0L);
        when(queryMapper.selectDetails(any(), any(), any(), any(), any(), anyLong(), anyLong()))
                .thenReturn(List.of());
        when(queryMapper.selectSupplierCodes()).thenReturn(List.of());
    }

    // ---------- 时间窗与参数校验 ----------

    @Test
    void summaryRejectsInvertedRange() {
        BizException ex = assertThrows(BizException.class,
                () -> service.summary(LocalDate.of(2026, 12, 31), FROM, null, null));

        assertEquals("开始日期不能晚于结束日期", ex.getMessage());
        verify(queryMapper, never()).summarize(any(), any(), any(), any());
    }

    @Test
    void summaryRejectsRangeTooLong() {
        BizException ex = assertThrows(BizException.class,
                () -> service.summary(LocalDate.of(2025, 1, 1), LocalDate.of(2026, 1, 2), null, null));

        assertEquals("统计区间最多 366 天", ex.getMessage());
    }

    @Test
    void summaryAllowsFullLeapYear() {
        LocalDate from = LocalDate.of(2024, 1, 1);
        LocalDate to = LocalDate.of(2024, 12, 31);

        SupplierReconcileViews.Summary summary = service.summary(from, to, null, null);

        assertEquals(from, summary.from());
        assertEquals(to, summary.to());
    }

    @Test
    void summaryRejectsLongKeyword() {
        BizException ex = assertThrows(BizException.class,
                () -> service.summary(FROM, TO, null, "供".repeat(33)));

        assertEquals("关键词最多 32 字", ex.getMessage());
    }

    @Test
    void summaryRejectsMissingSupplier() {
        when(queryMapper.countSupplier(9L)).thenReturn(0L);

        BizException ex = assertThrows(BizException.class, () -> service.summary(FROM, TO, 9L, null));

        assertEquals("供应商不存在：9", ex.getMessage());
    }

    @Test
    void summaryTreatsZeroSupplierIdAsUnspecifiedWithoutLookup() {
        service.summary(FROM, TO, 0L, null);

        verify(queryMapper, never()).countSupplier(anyLong());
        verify(queryMapper).summarize(any(), any(), eq(0L), isNull());
    }

    @Test
    void summaryTrimsKeywordAndSendsDayBounds() {
        service.summary(FROM, TO, null, "  华东  ");

        verify(queryMapper).summarize(LocalDateTime.of(2026, 12, 1, 0, 0),
                LocalDateTime.of(2027, 1, 1, 0, 0), null, "华东");
    }

    // ---------- 汇总口径 ----------

    @Test
    void summarySortsByRejectedThenArrivedWithUnspecifiedLast() {
        when(queryMapper.summarize(any(), any(), any(), any())).thenReturn(List.of(
                row(null, null, 500, 400, 100, 0, 2, 1, 3),
                row(2L, "深圳优选", 10, 10, 0, 0, 1, 1, 1),
                row(1L, "华东数码", 40, 30, 10, 0, 2, 1, 2)));

        SupplierReconcileViews.Summary summary = service.summary(FROM, TO, null, null);

        assertEquals(3, summary.rows().size());
        assertEquals(1L, summary.rows().get(0).supplierId());
        assertEquals(2L, summary.rows().get(1).supplierId());
        assertNull(summary.rows().get(2).supplierId());
        assertEquals(SupplierReconcileViews.UNSPECIFIED_NAME, summary.rows().get(2).supplierName());
    }

    @Test
    void summaryComputesPendingAndTotalsAsRowSum() {
        when(queryMapper.summarize(any(), any(), any(), any())).thenReturn(List.of(
                row(1L, "华东数码", 40, 30, 10, 6, 2, 1, 2),
                row(null, null, 500, 400, 100, 0, 3, 2, 5)));

        SupplierReconcileViews.Summary summary = service.summary(FROM, TO, null, null);

        assertEquals(4, summary.rows().get(0).pendingReturnQty());
        assertEquals(100, summary.rows().get(1).pendingReturnQty());
        assertEquals(540, summary.totals().arrivedQty());
        assertEquals(430, summary.totals().receivedQty());
        assertEquals(110, summary.totals().rejectedQty());
        assertEquals(6, summary.totals().returnedQty());
        assertEquals(104, summary.totals().pendingReturnQty());
        assertEquals(5, summary.totals().receiptCount());
        assertEquals(3, summary.totals().orderCount());
        assertEquals(7, summary.totals().skuCount());
    }

    @Test
    void summaryClampsNegativePending() {
        when(queryMapper.summarize(any(), any(), any(), any())).thenReturn(List.of(
                row(1L, "华东数码", 10, 5, 4, 6, 1, 1, 1)));

        SupplierReconcileViews.Summary summary = service.summary(FROM, TO, null, null);

        assertEquals(0, summary.rows().get(0).pendingReturnQty());
        assertEquals(0, summary.totals().pendingReturnQty());
    }

    @Test
    void summaryFallsBackToSupplierIdWhenNameMissing() {
        when(queryMapper.summarize(any(), any(), any(), any())).thenReturn(List.of(
                row(7L, "  ", 1, 1, 0, 0, 1, 1, 1)));

        SupplierReconcileViews.Summary summary = service.summary(FROM, TO, null, null);

        assertEquals("供应商 7", summary.rows().get(0).supplierName());
    }

    // ---------- 明细 ----------

    @Test
    void detailNormalizesSkuNoAndComputesOffset() {
        when(queryMapper.countDetails(any(), any(), any(), any(), any())).thenReturn(25L);
        when(queryMapper.selectDetails(any(), any(), any(), any(), any(), anyLong(), anyLong()))
                .thenReturn(List.of(detail(31L, 4, 2)));

        PageResult<SupplierReconcileViews.DetailRow> page =
                service.detail(FROM, TO, 1L, null, " sp000100-1001 ", 3, 10);

        assertEquals(25L, page.getTotal());
        assertEquals(1, page.getRecords().size());
        assertEquals(2, page.getRecords().get(0).pendingReturnQty());
        verify(queryMapper).countDetails(any(), any(), eq(1L), isNull(), eq("SP000100-1001"));
        verify(queryMapper).selectDetails(any(), any(), eq(1L), isNull(), eq("SP000100-1001"),
                eq(10L), eq(20L));
    }

    @Test
    void detailReturnsEmptyWithoutSecondQuery() {
        PageResult<SupplierReconcileViews.DetailRow> page =
                service.detail(FROM, TO, null, null, null, 1, 10);

        assertTrue(page.getRecords().isEmpty());
        assertEquals(0L, page.getTotal());
        verify(queryMapper, never()).selectDetails(any(), any(), any(), any(), any(), anyLong(), anyLong());
    }

    @Test
    void detailCapsPageSizeAtHundred() {
        when(queryMapper.countDetails(any(), any(), any(), any(), any())).thenReturn(500L);

        service.detail(FROM, TO, null, null, null, 1, 5000);

        verify(queryMapper).selectDetails(any(), any(), any(), any(), any(), eq(100L), eq(0L));
    }

    // ---------- 金额（M61） ----------

    @Test
    void summarySumsAmountsSkippingMissingRowsAndCountsThem() {
        when(queryMapper.summarize(any(), any(), any(), any())).thenReturn(List.of(
                row(1L, "华东数码", 40, 30, 10, 6, 2, 1, 2,
                        new BigDecimal("2640.00"), new BigDecimal("880.00"), new BigDecimal("528.00"), 0),
                row(null, null, 500, 400, 100, 0, 3, 2, 5,
                        null, null, null, 3)));

        SupplierReconcileViews.Summary summary = service.summary(FROM, TO, null, null);

        // 缺价供应商整行金额为 null（不是 0），合计只累加有价行
        assertNull(summary.rows().get(1).receivedAmount());
        assertEquals(3, summary.rows().get(1).missingCostCount());
        assertEquals(new BigDecimal("2640.00"), summary.totals().receivedAmount());
        assertEquals(new BigDecimal("880.00"), summary.totals().rejectedAmount());
        assertEquals(new BigDecimal("528.00"), summary.totals().returnedAmount());
        assertEquals(3, summary.totals().missingCostCount());
    }

    @Test
    void summaryAddsAmountsAcrossSuppliers() {
        when(queryMapper.summarize(any(), any(), any(), any())).thenReturn(List.of(
                row(1L, "华东数码", 40, 30, 10, 6, 2, 1, 2,
                        new BigDecimal("100.10"), new BigDecimal("10.10"), new BigDecimal("1.10"), 0),
                row(2L, "深圳优选", 10, 10, 0, 0, 1, 1, 1,
                        new BigDecimal("200.20"), BigDecimal.ZERO, BigDecimal.ZERO, 0)));

        SupplierReconcileViews.Summary summary = service.summary(FROM, TO, null, null);

        assertEquals(new BigDecimal("300.30"), summary.totals().receivedAmount());
        assertEquals(new BigDecimal("10.10"), summary.totals().rejectedAmount());
        assertEquals(0, summary.totals().missingCostCount());
    }

    @Test
    void summaryKeepsAmountsNullWhenNothingPriced() {
        when(queryMapper.summarize(any(), any(), any(), any())).thenReturn(List.of(
                row(null, null, 5, 5, 0, 0, 1, 1, 1, null, null, null, 1)));

        SupplierReconcileViews.Summary summary = service.summary(FROM, TO, null, null);

        // 「全区间没有一行有价」与「合计 0 元」是两件事：前者必须是 null
        assertNull(summary.totals().receivedAmount());
        assertNull(summary.totals().rejectedAmount());
        assertEquals(1, summary.totals().missingCostCount());
    }

    @Test
    void detailCarriesSnapshotPriceAndAmounts() {
        when(queryMapper.countDetails(any(), any(), any(), any(), any())).thenReturn(1L);
        when(queryMapper.selectDetails(any(), any(), any(), any(), any(), anyLong(), anyLong()))
                .thenReturn(List.of(detail(31L, 2, 1, new BigDecimal("88.50"))));

        SupplierReconcileViews.DetailRow row = service.detail(FROM, TO, 1L, null, null, 1, 10)
                .getRecords().get(0);

        assertEquals(new BigDecimal("88.50"), row.unitPrice());
        assertEquals(new BigDecimal("531.00"), row.receivedAmount());
        assertEquals(new BigDecimal("177.00"), row.rejectedAmount());
        assertEquals(new BigDecimal("88.50"), row.returnedAmount());
    }

    @Test
    void detailLeavesAmountsNullWhenCostMissing() {
        when(queryMapper.countDetails(any(), any(), any(), any(), any())).thenReturn(1L);
        when(queryMapper.selectDetails(any(), any(), any(), any(), any(), anyLong(), anyLong()))
                .thenReturn(List.of(detail(31L, 2, 1, null)));

        SupplierReconcileViews.DetailRow row = service.detail(FROM, TO, 1L, null, null, 1, 10)
                .getRecords().get(0);

        assertNull(row.unitPrice());
        assertNull(row.receivedAmount());
        assertNull(row.rejectedAmount());
        assertNull(row.returnedAmount());
        // 件数照旧：缺价只影响金额，不影响对账件数
        assertEquals(8, row.arrivedQty());
    }

    // ---------- 导出 ----------

    @Test
    void exportRejectsTooManyRows() {
        when(queryMapper.countDetails(any(), any(), any(), any(), any()))
                .thenReturn(SupplierReconcileService.MAX_EXPORT_ROWS + 1);

        BizException ex = assertThrows(BizException.class, () -> service.export(FROM, TO, null));

        assertEquals("明细超过 20000 行，请缩小统计区间后再导出", ex.getMessage());
        verify(queryMapper, never()).summarize(any(), any(), any(), any());
    }

    @Test
    void exportWritesBomHeaderAndSupplierRows() {
        when(queryMapper.countDetails(any(), any(), any(), any(), any())).thenReturn(3L);
        when(queryMapper.summarize(any(), any(), any(), any())).thenReturn(List.of(
                row(null, null, 500, 400, 100, 0, 3, 2, 5),
                row(1L, "华东数码", 40, 30, 10, 6, 2, 1, 2,
                        new BigDecimal("2640.00"), new BigDecimal("880.00"), new BigDecimal("528.00"), 0)));
        when(queryMapper.selectSupplierCodes()).thenReturn(List.of(new SupplierCodeRow(1L, "SUP0001", "华东数码")));

        String csv = new String(service.export(FROM, TO, null), StandardCharsets.UTF_8);

        assertTrue(csv.startsWith(CsvCodec.BOM + "supplierCode,supplierName,from,to"));
        List<List<String>> parsed = new CsvCodec().parse(csv);
        assertEquals(3, parsed.size());
        assertEquals("supplierCode", parsed.get(0).get(0));
        // 未指定供应商恒定排最后，即便它的拒收件数更大
        assertEquals(List.of("SUP0001", "华东数码", "2026-12-01", "2026-12-31",
                "40", "30", "10", "6", "4", "2640.00", "880.00", "528.00", "2", "1", "2"), parsed.get(1));
        assertEquals("", parsed.get(2).get(0));
        assertEquals(SupplierReconcileViews.UNSPECIFIED_NAME, parsed.get(2).get(1));
        // 缺价行整体没有金额：三个金额单元格留空（不写 0），件数与计数照常
        assertEquals(List.of("", "未指定供应商", "2026-12-01", "2026-12-31",
                "500", "400", "100", "0", "100", "", "", "", "3", "2", "5"), parsed.get(2));
    }

    // ---------- 日期解析 ----------

    @Test
    void parseDateReadsIsoDate() {
        assertEquals(LocalDate.of(2026, 12, 1), SupplierReconcileService.parseDate("2026-12-01"));
        assertEquals(LocalDate.of(2026, 12, 1), SupplierReconcileService.parseDate(" 2026-12-01 "));
    }

    @Test
    void parseDateRejectsBadFormatWithChineseMessage() {
        for (String bad : List.of("2026/12/01", "2026-13-01", "20261201", "2026-12-1", "", " ")) {
            BizException e = assertThrows(BizException.class,
                    () -> SupplierReconcileService.parseDate(bad), bad);
            assertEquals("日期格式不正确", e.getMessage(), bad);
        }
        assertThrows(BizException.class, () -> SupplierReconcileService.parseDate(null));
    }

    // ---------- 桩数据 ----------

    private static SupplierReconcileRow row(Long supplierId, String supplierName, int arrived, int received,
                                            int rejected, int returned, int receipts, int orders, int skus) {
        return row(supplierId, supplierName, arrived, received, rejected, returned, receipts, orders, skus,
                null, null, null, 0);
    }

    private static SupplierReconcileRow row(Long supplierId, String supplierName, int arrived, int received,
                                            int rejected, int returned, int receipts, int orders, int skus,
                                            BigDecimal receivedAmount, BigDecimal rejectedAmount,
                                            BigDecimal returnedAmount, int missingCostCount) {
        return new SupplierReconcileRow(supplierId, supplierName, arrived, received, rejected, returned,
                receipts, orders, skus, receivedAmount, rejectedAmount, returnedAmount, missingCostCount);
    }

    private static SupplierReconcileDetailRow detail(Long itemId, int rejected, int returned) {
        return detail(itemId, rejected, returned, null);
    }

    private static SupplierReconcileDetailRow detail(Long itemId, int rejected, int returned, BigDecimal unitPrice) {
        return new SupplierReconcileDetailRow(itemId, "RR20261225000001", LocalDateTime.of(2026, 12, 20, 10, 0),
                "RP20261225000001", 1L, "华东数码", 1001L, "SP000100-1001", "星河银 12GB+512GB",
                rejected + 6, 6, rejected, returned, unitPrice,
                unitPrice == null ? null : unitPrice.multiply(BigDecimal.valueOf(6)),
                unitPrice == null ? null : unitPrice.multiply(BigDecimal.valueOf(rejected)),
                unitPrice == null ? null : unitPrice.multiply(BigDecimal.valueOf(returned)));
    }
}
