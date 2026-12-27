package com.yichen.mall.replenish.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.dto.SupplierQualityRows;
import com.yichen.mall.replenish.dto.SupplierQualityViews;
import com.yichen.mall.replenish.mapper.SupplierQualityQueryMapper;
import com.yichen.mall.replenish.mapper.SupplierReconcileQueryMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 供应商质量分级（M70）：三分率之和、退货两率与无拒收、评级三档与样本门槛、
 * 趋势带宽边界、评级升降、排序与合计重算、详情 0 归一与截断、最差排行与 limit。
 *
 * <p>纯读：断言都在返回结构、比率算法与排序上，不涉及写库。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SupplierQualityServiceTest {

    private static final BigDecimal AMOUNT = new BigDecimal("1864.00");

    @Mock
    private SupplierQualityQueryMapper qualityMapper;

    @Mock
    private SupplierReconcileQueryMapper reconcileMapper;

    private SupplierQualityService service;

    @BeforeEach
    void setUp() {
        service = new SupplierQualityService(qualityMapper, reconcileMapper);
        when(reconcileMapper.countSupplier(anyLong())).thenReturn(1L);
        when(reconcileMapper.selectSupplierCodes()).thenReturn(List.of());
        when(qualityMapper.selectBySupplier(any(), any(), any())).thenReturn(List.of());
        when(qualityMapper.selectMonthly(any(), any(), any())).thenReturn(List.of());
        when(qualityMapper.selectLines(any(), any(), any())).thenReturn(List.of());
    }

    // ---------- 三分率 ----------

    @Test
    void threeRatesSumToHundredAndReceiveRateIsComplement() {
        SupplierQualityViews.Metrics metrics = service.metricsOf(row(1L, "华东", 180, 170, 6, 4, 0, AMOUNT, 0));

        assertEquals(180, metrics.arrivedQty());
        assertEquals(176, metrics.receivedQty());
        assertEquals(new BigDecimal("94.44"), metrics.qualifiedRate());
        assertEquals(new BigDecimal("3.33"), metrics.concedeRate());
        assertEquals(new BigDecimal("2.22"), metrics.rejectRate());
        assertEquals(new BigDecimal("97.78"), metrics.receiveRate());
    }

    @Test
    void threeRatesSumToHundredWhenNumbersAreClean() {
        // 100 件里 96 合格 / 2 让步 / 2 拒收：三个率都整除，之和恰好 100.00
        SupplierQualityViews.Metrics metrics = service.metricsOf(row(1L, "华东", 100, 96, 2, 2, 0, AMOUNT, 0));

        assertEquals(new BigDecimal("96.00"), metrics.qualifiedRate());
        assertEquals(new BigDecimal("2.00"), metrics.concedeRate());
        assertEquals(new BigDecimal("2.00"), metrics.rejectRate());
        assertEquals(new BigDecimal("100.00"), metrics.qualifiedRate()
                .add(metrics.concedeRate()).add(metrics.rejectRate()));
    }

    @Test
    void ratesAreNullWhenNothingArrived() {
        SupplierQualityViews.Metrics metrics = service.metricsOf((SupplierQualityRows.SupplierQtyRow) null);

        assertEquals(0, metrics.arrivedQty());
        assertNull(metrics.qualifiedRate());
        assertNull(metrics.concedeRate());
        assertNull(metrics.rejectRate());
        assertNull(metrics.receiveRate());
        assertNull(metrics.returnRate());
        assertNull(metrics.pendingReturnRate());
        assertNull(metrics.receivedAmount());
    }

    @Test
    void returnRatesAreNullWithoutRejection() {
        SupplierQualityViews.Metrics metrics = service.metricsOf(row(1L, "华东", 100, 100, 0, 0, 0, AMOUNT, 0));

        assertNull(metrics.returnRate());
        assertNull(metrics.pendingReturnRate());
        assertEquals(0, metrics.pendingReturnQty());
    }

    @Test
    void pendingReturnIsRejectedMinusReturned() {
        SupplierQualityViews.Metrics metrics = service.metricsOf(row(1L, "华东", 100, 86, 4, 10, 4, AMOUNT, 0));

        assertEquals(6, metrics.pendingReturnQty());
        assertEquals(new BigDecimal("40.00"), metrics.returnRate());
        assertEquals(new BigDecimal("60.00"), metrics.pendingReturnRate());
    }

    @Test
    void pendingReturnNeverGoesNegative() {
        SupplierQualityViews.Metrics metrics = service.metricsOf(row(1L, "华东", 100, 80, 8, 10, 12, AMOUNT, 0));

        assertEquals(0, metrics.pendingReturnQty());
        assertEquals(new BigDecimal("0.00"), metrics.pendingReturnRate());
    }

    // ---------- 评级 ----------

    @Test
    void gradeIsNullBelowSampleThreshold() {
        assertNull(SupplierQualityService.gradeOf(
                service.metricsOf(row(1L, "新供应商", 99, 50, 0, 49, 0, null, 0))));
    }

    @Test
    void gradeAWhenRejectLowAndReturnOk() {
        assertEquals("A", SupplierQualityService.gradeOf(
                service.metricsOf(row(1L, "华东", 100, 98, 0, 2, 0, AMOUNT, 0))));
    }

    @Test
    void gradeAWhenNoRejectionAtAll() {
        assertEquals("A", SupplierQualityService.gradeOf(
                service.metricsOf(row(1L, "华东", 120, 112, 8, 0, 0, AMOUNT, 0))));
    }

    @Test
    void gradeCAtRejectThresholdInclusive() {
        assertEquals("C", SupplierQualityService.gradeOf(
                service.metricsOf(row(1L, "华东", 100, 95, 0, 5, 0, AMOUNT, 0))));
    }

    @Test
    void gradeCWhenReturnRateTooHigh() {
        // 拒收率只有 3%（B 的区间），但拒收的 2 件里有 2 件退回（100% > 50%）→ C
        assertEquals("C", SupplierQualityService.gradeOf(
                service.metricsOf(row(1L, "华东", 100, 97, 0, 3, 2, AMOUNT, 0))));
    }

    @Test
    void gradeBWhenRejectBetweenThresholds() {
        assertEquals("B", SupplierQualityService.gradeOf(
                service.metricsOf(row(1L, "华东", 100, 97, 0, 3, 0, AMOUNT, 0))));
    }

    @Test
    void gradeBWhenRejectLowButReturnTooHighForA() {
        // 拒收 2.00 满足 A 的拒收条件，但退货率 50.00 超过 A 的 20.00，又没到 C 的 > 50.00
        assertEquals("B", SupplierQualityService.gradeOf(
                service.metricsOf(row(1L, "华东", 100, 98, 0, 2, 1, AMOUNT, 0))));
    }

    @Test
    void gradeNeverBothAAndCWhenReturnHighAndRejectLow() {
        String grade = SupplierQualityService.gradeOf(
                service.metricsOf(row(1L, "华东", 100, 99, 0, 1, 1, AMOUNT, 0)));

        assertEquals("C", grade);
    }

    // ---------- 趋势与升降 ----------

    @Test
    void trendImproveWorsenFlat() {
        assertEquals(1, SupplierQualityService.trendOf(new BigDecimal("4.00"), new BigDecimal("6.00")));
        assertEquals(2, SupplierQualityService.trendOf(new BigDecimal("6.00"), new BigDecimal("4.00")));
        assertEquals(0, SupplierQualityService.trendOf(new BigDecimal("5.30"), new BigDecimal("5.00")));
    }

    @Test
    void trendBandBoundaryIsHalfPoint() {
        assertEquals(2, SupplierQualityService.trendOf(new BigDecimal("5.50"), new BigDecimal("5.00")));
        assertEquals(0, SupplierQualityService.trendOf(new BigDecimal("5.49"), new BigDecimal("5.00")));
        assertEquals(1, SupplierQualityService.trendOf(new BigDecimal("4.50"), new BigDecimal("5.00")));
        assertEquals(0, SupplierQualityService.trendOf(new BigDecimal("5.00"), new BigDecimal("5.00")));
    }

    @Test
    void trendIsNullWhenEitherSideMissing() {
        assertNull(SupplierQualityService.trendOf(null, new BigDecimal("5.00")));
        assertNull(SupplierQualityService.trendOf(new BigDecimal("5.00"), null));
    }

    @Test
    void gradeChangeUpDownFlatAndUnknown() {
        assertEquals(1, SupplierQualityService.gradeChangeOf("A", "B"));
        assertEquals(2, SupplierQualityService.gradeChangeOf("C", "B"));
        assertEquals(0, SupplierQualityService.gradeChangeOf("B", "B"));
        assertNull(SupplierQualityService.gradeChangeOf("A", null));
        assertNull(SupplierQualityService.gradeChangeOf(null, "C"));
    }

    @Test
    void watchOnGradeCAndOnWorsening() {
        assertTrue(SupplierQualityService.watchOf("C", 0));
        assertTrue(SupplierQualityService.watchOf("B", 2));
        assertFalse(SupplierQualityService.watchOf("A", 1));
        assertFalse(SupplierQualityService.watchOf(null, null));
    }

    // ---------- 排行与合计 ----------

    @Test
    void sortPutsUnspecifiedLast() {
        when(qualityMapper.selectBySupplier(any(), any(), any())).thenReturn(List.of(
                row(1L, "华东", 100, 95, 0, 5, 0, AMOUNT, 0),
                row(2L, "深圳", 100, 98, 0, 2, 0, AMOUNT, 0),
                row(null, null, 100, 97, 0, 3, 0, AMOUNT, 0)));

        SupplierQualityViews.Summary summary = service.summary(90, null);

        assertEquals(3, summary.suppliers().size());
        assertEquals(1L, summary.suppliers().get(0).supplierId());
        assertEquals("C", summary.suppliers().get(0).grade());
        assertEquals(2L, summary.suppliers().get(1).supplierId());
        assertNull(summary.suppliers().get(2).supplierId());
        assertEquals("未指定供应商", summary.suppliers().get(2).name());
    }

    @Test
    void sortPutsGradeCBeforeA() {
        when(qualityMapper.selectBySupplier(any(), any(), any())).thenReturn(List.of(
                row(1L, "华东", 100, 98, 0, 2, 0, AMOUNT, 0),
                row(2L, "深圳", 100, 95, 0, 5, 0, AMOUNT, 0)));

        SupplierQualityViews.Summary summary = service.summary(90, null);

        assertEquals(2L, summary.suppliers().get(0).supplierId());
        assertEquals("C", summary.suppliers().get(0).grade());
        assertEquals(1L, summary.suppliers().get(1).supplierId());
        assertEquals("A", summary.suppliers().get(1).grade());
    }

    @Test
    void totalsAreSummedAndRatesRecomputed() {
        when(qualityMapper.selectBySupplier(any(), any(), any())).thenReturn(List.of(
                row(1L, "华东", 100, 98, 0, 2, 0, new BigDecimal("100.00"), 0),
                row(2L, "深圳", 300, 270, 0, 30, 0, new BigDecimal("900.00"), 0)));

        SupplierQualityViews.Metrics totals = service.summary(90, null).totals();

        assertEquals(400, totals.arrivedQty());
        assertEquals(32, totals.rejectedQty());
        // 按合计重算 8.00，而不是 (2.00 + 10.00) / 2 = 6.00
        assertEquals(new BigDecimal("8.00"), totals.rejectRate());
        assertEquals(new BigDecimal("1000.00"), totals.receivedAmount());
    }

    @Test
    void compareIsAllNullWhenNoPreviousWindow() {
        // 第一次调用是本窗口，第二次是上一等长窗口（空）
        when(qualityMapper.selectBySupplier(any(), any(), any())).thenReturn(
                List.of(row(1L, "华东", 120, 114, 0, 6, 0, AMOUNT, 0)),
                List.of());

        SupplierQualityViews.SupplierRow supplier = service.summary(90, null).suppliers().get(0);

        assertNull(supplier.prev().arrivedQty());
        assertNull(supplier.prev().rejectRate());
        assertNull(supplier.prev().rejectRateDelta());
        assertNull(supplier.trend());
        assertNull(supplier.gradeChange());
    }

    @Test
    void compareUsesPreviousEqualLengthWindow() {
        when(qualityMapper.selectBySupplier(any(), any(), any())).thenReturn(
                List.of(row(1L, "华东", 100, 97, 0, 3, 0, AMOUNT, 0)),
                List.of(row(1L, "华东", 100, 90, 0, 10, 0, AMOUNT, 0)));

        SupplierQualityViews.SupplierRow supplier = service.summary(90, null).suppliers().get(0);

        assertEquals(100, supplier.prev().arrivedQty());
        assertEquals(new BigDecimal("10.00"), supplier.prev().rejectRate());
        assertEquals(new BigDecimal("-7.00"), supplier.prev().rejectRateDelta());
        assertEquals(1, supplier.trend());
        // 上期 C（10%）→ 本期 B（3%）：升级
        assertEquals("B", supplier.grade());
        assertEquals(1, supplier.gradeChange());
    }

    // ---------- 详情 ----------

    @Test
    void detailTreatsNullAndZeroAsUnspecifiedSupplier() {
        service.detail(null, 90);
        service.detail(0L, 90);

        verify(qualityMapper, times(4)).selectBySupplier(any(), any(), eq(0L));
    }

    @Test
    void detailTruncatesRowsAtHundred() {
        List<SupplierQualityRows.QualityLineRow> lines = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            lines.add(new SupplierQualityRows.QualityLineRow("RP" + i, 1L, "华东", "SP000100-0001", "演示",
                    LocalDateTime.of(2026, 12, 10, 10, 0), 10, 9, 0, 1, 0, new BigDecimal("112.50")));
        }
        when(qualityMapper.selectBySupplier(any(), any(), any())).thenReturn(
                List.of(row(1L, "华东", 1010, 909, 0, 101, 0, AMOUNT, 0)));
        when(qualityMapper.selectLines(any(), any(), any())).thenReturn(lines);

        SupplierQualityViews.Detail detail = service.detail(1L, 90);

        assertTrue(detail.rowsTruncated());
        assertEquals(100, detail.rows().size());
        assertEquals("C", detail.grade());
    }

    @Test
    void detailWithoutArrivalsKeepsEmptyMetrics() {
        SupplierQualityViews.Detail detail = service.detail(1L, 90);

        assertEquals(0, detail.metrics().arrivedQty());
        assertNull(detail.grade());
        assertNull(detail.trend());
        assertEquals(List.of(), detail.rows());
    }

    // ---------- 最差排行 ----------

    @Test
    void worstSkipsRowsWithoutRejectionAndAppliesLimit() {
        when(qualityMapper.selectLines(any(), any(), any())).thenReturn(List.of(
                line("RP1", 1L, "华东", 20, 6),
                line("RP2", 2L, "深圳", 20, 3),
                line("RP3", 1L, "华东", 20, 0),
                line("RP4", null, null, 20, 0),
                line("RP5", 2L, "深圳", 20, 1)));

        SupplierQualityViews.Worst worst = service.worst(90, 2);

        assertEquals(2, worst.items().size());
        assertEquals(6, worst.items().get(0).rejectedQty());
        assertEquals(new BigDecimal("30.00"), worst.items().get(0).rejectRate());
        assertEquals(3, worst.items().get(1).rejectedQty());
    }

    @Test
    void worstRejectsLimitOutOfRange() {
        BizException error = assertThrows(BizException.class, () -> service.worst(90, 21));

        assertTrue(error.getMessage().contains("条数只能是 1~20 条"));
    }

    // ---------- 参数 ----------

    @Test
    void daysFallBackToDefault() {
        assertEquals(90, service.summary(45, null).days());
        assertEquals("近 90 天", service.summary(null, null).label());
        assertEquals(30, service.summary(30, null).days());
    }

    @Test
    void parseDaysTreatsNonNumericAndBlankAsNull() {
        // 非数字 / 空串 / 全空白都只是「没传」，交给 normalizeDays 回落 90，而不是抛 500
        assertNull(SupplierQualityService.parseDays("abc"));
        assertNull(SupplierQualityService.parseDays(""));
        assertNull(SupplierQualityService.parseDays("   "));
        assertNull(SupplierQualityService.parseDays(null));
        assertEquals(180, SupplierQualityService.parseDays(" 180 "));
        // 数字但不在集合内由 normalizeDays 回落，parseDays 只负责转整数
        assertEquals(45, SupplierQualityService.parseDays("45"));
    }

    @Test
    void parseLimitRejectsNonNumericWithSameMessage() {
        BizException error = assertThrows(BizException.class, () -> SupplierQualityService.parseLimit("abc"));

        assertTrue(error.getMessage().contains("条数只能是 1~20 条"));
        assertNull(SupplierQualityService.parseLimit(null));
        assertNull(SupplierQualityService.parseLimit(" "));
        assertEquals(20, SupplierQualityService.parseLimit("20"));
    }

    // ---------- 造数 ----------

    private static SupplierQualityRows.SupplierQtyRow row(Long supplierId, String name, int arrived, int qualified,
                                                          int conceded, int rejected, int returned,
                                                          BigDecimal amount, int missing) {
        return new SupplierQualityRows.SupplierQtyRow(supplierId, name, arrived, qualified, conceded, rejected,
                returned, amount, missing);
    }

    private static SupplierQualityRows.QualityLineRow line(String replenishNo, Long supplierId, String name,
                                                           int arrived, int rejected) {
        return new SupplierQualityRows.QualityLineRow(replenishNo, supplierId, name, "SP000100-0001", "演示",
                LocalDateTime.of(2026, 12, 10, 10, 0), arrived, arrived - rejected, 0, rejected, 0,
                new BigDecimal("112.50"));
    }
}
