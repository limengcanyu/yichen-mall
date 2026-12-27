package com.yichen.mall.replenish.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.dto.SupplierEvalRows;
import com.yichen.mall.replenish.dto.SupplierEvalViews;
import com.yichen.mall.replenish.mapper.SupplierCodeRow;
import com.yichen.mall.replenish.mapper.SupplierEvalQueryMapper;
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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 供应商交付绩效（M69）：分位、准时边界（当天算准时）、三类分母为 0、
 * 分月合并、排序与未指定分组、关注标记、参数回落与 limit 边界、详情截断。
 *
 * <p>纯读：断言都在「返回结构」与「比率/分位算法」上，不涉及写库。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SupplierEvalServiceTest {

    private static final LocalDate ORDERED = LocalDate.of(2026, 12, 1);

    @Mock
    private SupplierEvalQueryMapper evalMapper;

    @Mock
    private SupplierReconcileQueryMapper reconcileMapper;

    private SupplierEvalService service;

    @BeforeEach
    void setUp() {
        service = new SupplierEvalService(evalMapper, reconcileMapper);
        when(reconcileMapper.countSupplier(anyLong())).thenReturn(1L);
        when(reconcileMapper.selectSupplierCodes()).thenReturn(List.of());
        when(reconcileMapper.summarize(any(), any(), any(), any())).thenReturn(List.of());
        when(evalMapper.selectDeliveredOrders(any(), any(), any())).thenReturn(List.of());
        when(evalMapper.selectPendingBySupplier(any())).thenReturn(List.of());
        when(evalMapper.selectMonthlyQuantities(any(), any(), any())).thenReturn(List.of());
    }

    // ---------- 分位 ----------

    @Test
    void percentileUsesNearestRank() {
        List<Integer> days = List.of(3, 5, 7, 9);

        assertEquals(5, SupplierEvalService.percentile(days, 50));
        assertEquals(9, SupplierEvalService.percentile(days, 90));
    }

    @Test
    void percentileHandlesSingleSampleAndEmpty() {
        assertEquals(7, SupplierEvalService.percentile(List.of(7), 50));
        assertEquals(7, SupplierEvalService.percentile(List.of(7), 90));
        assertNull(SupplierEvalService.percentile(List.of(), 50));
    }

    @Test
    void percentileOfTenSamples() {
        List<Integer> days = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            days.add(i);
        }

        assertEquals(5, SupplierEvalService.percentile(days, 50));
        assertEquals(9, SupplierEvalService.percentile(days, 90));
    }

    // ---------- 准时判定 ----------

    @Test
    void sameDayArrivalCountsOnTime() {
        SupplierEvalRows.EvalOrderRow row = order(1L, LocalDate.of(2026, 12, 10),
                at(2026, 12, 10, 9));

        assertEquals(0, SupplierEvalService.lateDaysOf(row));
    }

    @Test
    void arrivalOneDayLaterIsLate() {
        SupplierEvalRows.EvalOrderRow row = order(1L, LocalDate.of(2026, 12, 10),
                at(2026, 12, 11, 8));

        assertEquals(1, SupplierEvalService.lateDaysOf(row));
    }

    @Test
    void noDueDateNeverCountsAsLate() {
        SupplierEvalRows.EvalOrderRow row = order(1L, null, at(2026, 12, 11, 8));

        assertEquals(0, SupplierEvalService.lateDaysOf(row));
    }

    // ---------- 比率分母为 0 ----------

    @Test
    void emptyMetricsGiveNullRates() {
        SupplierEvalViews.Metrics metrics = service.metricsOf(List.of(),
                SupplierEvalService.Quantities.EMPTY, 0);

        assertEquals(0, metrics.deliveredOrders());
        assertNull(metrics.onTimeRate());
        assertNull(metrics.coverRate());
        assertNull(metrics.rejectRate());
        assertNull(metrics.receiveRate());
        assertNull(metrics.returnRate());
        assertNull(metrics.p50Days());
        assertNull(metrics.avgLateDays());
        assertNull(metrics.maxLateDays());
    }

    @Test
    void noRejectedMeansReturnRateNullNotZero() {
        SupplierEvalViews.Metrics metrics = service.metricsOf(List.of(),
                new SupplierEvalService.Quantities(100, 100, 0, 0, null, 0), 0);

        assertNull(metrics.returnRate());
        assertEquals(new BigDecimal("0.00"), metrics.rejectRate());
        assertEquals(new BigDecimal("100.00"), metrics.receiveRate());
    }

    @Test
    void rejectAndReceiveRatesSumToHundred() {
        SupplierEvalViews.Metrics metrics = service.metricsOf(List.of(),
                new SupplierEvalService.Quantities(120, 110, 10, 6, null, 0), 0);

        assertEquals(new BigDecimal("8.33"), metrics.rejectRate());
        assertEquals(new BigDecimal("91.67"), metrics.receiveRate());
        assertEquals(new BigDecimal("60.00"), metrics.returnRate());
        assertEquals(4, metrics.pendingReturnQty());
    }

    // ---------- 汇总 ----------

    @Test
    void summaryGroupsBySupplierAndSumsTotals() {
        when(evalMapper.selectDeliveredOrders(any(), any(), isNull())).thenReturn(List.of(
                order(1L, LocalDate.of(2026, 12, 10), at(2026, 12, 9, 8)),
                order(1L, LocalDate.of(2026, 12, 10), at(2026, 12, 14, 8)),
                order(null, null, at(2026, 12, 12, 8))));
        when(reconcileMapper.summarize(any(), any(), isNull(), isNull())).thenReturn(List.of(
                qty(1L, "甲供应商", 100, 90, 10, 4, new BigDecimal("900.00"), 0),
                qty(null, null, 20, 20, 0, 0, null, 2)));

        SupplierEvalViews.Summary summary = service.summary(90, null);

        assertEquals(3, summary.totals().deliveredOrders());
        assertEquals(2, summary.totals().withDueOrders());
        assertEquals(1, summary.totals().onTimeOrders());
        assertEquals(1, summary.totals().lateOrders());
        assertEquals(new BigDecimal("50.00"), summary.totals().onTimeRate());
        assertEquals(120, summary.totals().arrivedQty());
        assertEquals(new BigDecimal("900.00"), summary.totals().receivedAmount());
        assertEquals(2, summary.totals().missingCostRows());

        assertEquals(2, summary.suppliers().size());
        // 未指定供应商恒排最后
        assertEquals(1L, summary.suppliers().get(0).supplierId());
        assertNull(summary.suppliers().get(1).supplierId());
        assertEquals("未指定供应商", summary.suppliers().get(1).name());
    }

    @Test
    void summaryOrdersLateFirstThenRejectRate() {
        when(evalMapper.selectDeliveredOrders(any(), any(), isNull())).thenReturn(List.of(
                order(2L, LocalDate.of(2026, 12, 2), at(2026, 12, 1, 8)),
                order(3L, null, at(2026, 12, 1, 8))));
        when(reconcileMapper.summarize(any(), any(), isNull(), isNull())).thenReturn(List.of(
                qty(2L, "乙", 100, 70, 30, 0, null, 0),
                qty(3L, "丙", 100, 99, 1, 0, null, 0)));

        SupplierEvalViews.Summary summary = service.summary(90, null);

        // 2 号没有超期但拒收率 30%，3 号没交期且拒收 1% → 按拒收率倒序
        assertEquals(2L, summary.suppliers().get(0).supplierId());
        assertEquals(3L, summary.suppliers().get(1).supplierId());
    }

    @Test
    void pendingOnlySupplierAppearsWithZeroDelivered() {
        when(evalMapper.selectPendingBySupplier(isNull())).thenReturn(List.of(
                new SupplierEvalRows.PendingRow(9L, "丁供应商", 2)));

        SupplierEvalViews.Summary summary = service.summary(90, null);

        assertEquals(1, summary.suppliers().size());
        assertEquals(9L, summary.suppliers().get(0).supplierId());
        assertEquals(2, summary.suppliers().get(0).metrics().pendingOrders());
        assertEquals(0, summary.suppliers().get(0).metrics().deliveredOrders());
        assertEquals(2, summary.totals().pendingOrders());
    }

    @Test
    void codeIsEmptyForUnspecifiedSupplier() {
        when(evalMapper.selectDeliveredOrders(any(), any(), isNull())).thenReturn(List.of(
                order(5L, null, at(2026, 12, 1, 8)),
                order(null, null, at(2026, 12, 1, 8))));
        when(reconcileMapper.selectSupplierCodes()).thenReturn(List.of(
                new SupplierCodeRow(5L, "SUP0005", "戊供应商")));

        SupplierEvalViews.Summary summary = service.summary(90, null);

        SupplierEvalViews.SupplierRow specified = summary.suppliers().stream()
                .filter(row -> row.supplierId() != null).findFirst().orElseThrow();
        SupplierEvalViews.SupplierRow unspecified = summary.suppliers().stream()
                .filter(row -> row.supplierId() == null).findFirst().orElseThrow();

        assertEquals("SUP0005", specified.code());
        assertEquals("", unspecified.code());
    }

    // ---------- 关注标记 ----------

    @Test
    void watchTriggersOnLateOrder() {
        SupplierEvalViews.Metrics metrics = service.metricsOf(
                List.of(order(1L, LocalDate.of(2026, 12, 5), at(2026, 12, 8, 8))),
                new SupplierEvalService.Quantities(10, 10, 0, 0, null, 0), 0);

        assertTrue(SupplierEvalService.watchOf(metrics));
    }

    @Test
    void watchIgnoresSmallSampleRejectRate() {
        // 30% 拒收但只有 10 件：小样本不构成关注（阈值要求 >= 100 件）
        SupplierEvalViews.Metrics metrics = service.metricsOf(List.of(),
                new SupplierEvalService.Quantities(10, 7, 3, 0, null, 0), 0);

        assertEquals(new BigDecimal("30.00"), metrics.rejectRate());
        assertFalse(SupplierEvalService.watchOf(metrics));
    }

    @Test
    void watchTriggersOnLargeSampleBadQuality() {
        SupplierEvalViews.Metrics metrics = service.metricsOf(List.of(),
                new SupplierEvalService.Quantities(200, 180, 20, 0, null, 0), 0);

        assertEquals(new BigDecimal("10.00"), metrics.rejectRate());
        assertTrue(SupplierEvalService.watchOf(metrics));
    }

    // ---------- 参数 ----------

    @Test
    void daysFallBackToNinety() {
        assertEquals(90, SupplierEvalService.normalizeDays(null));
        assertEquals(90, SupplierEvalService.normalizeDays(45));
        assertEquals(30, SupplierEvalService.normalizeDays(30));
        assertEquals(180, SupplierEvalService.normalizeDays(180));
    }

    @Test
    void labelIsChineseRangeName() {
        assertEquals("近 90 天", SupplierEvalService.label(90));
    }

    @Test
    void parseDaysTreatsNonNumericAsAbsent() {
        // days=abc / 空串都只是「没传」，回落 90（不再由 Spring 兜底成 500）
        assertNull(SupplierEvalService.parseDays("abc"));
        assertNull(SupplierEvalService.parseDays(""));
        assertNull(SupplierEvalService.parseDays("  "));
        assertNull(SupplierEvalService.parseDays(null));
        assertEquals(30, SupplierEvalService.parseDays(" 30 "));
        assertEquals(45, SupplierEvalService.parseDays("45"));
    }

    @Test
    void parseLimitRejectsNonNumeric() {
        BizException ex = assertThrows(BizException.class, () -> SupplierEvalService.parseLimit("x"));
        assertEquals("条数只能是 1~20 条", ex.getMessage());
        assertNull(SupplierEvalService.parseLimit(""));
        assertEquals(5, SupplierEvalService.parseLimit("5"));
    }

    @Test
    void limitRejectsOutOfRange() {
        assertEquals(10, SupplierEvalService.normalizeLimit(null));
        assertEquals(1, SupplierEvalService.normalizeLimit(1));

        BizException ex = assertThrows(BizException.class, () -> SupplierEvalService.normalizeLimit(0));
        assertEquals("条数只能是 1~20 条", ex.getMessage());
        BizException tooMany = assertThrows(BizException.class, () -> SupplierEvalService.normalizeLimit(21));
        assertEquals("条数只能是 1~20 条", tooMany.getMessage());
    }

    @Test
    void unknownSupplierRejected() {
        when(reconcileMapper.countSupplier(anyLong())).thenReturn(0L);

        BizException ex = assertThrows(BizException.class, () -> service.summary(90, 7L));
        assertEquals("供应商不存在：7", ex.getMessage());
    }

    // ---------- 超期排行 ----------

    @Test
    void lateRankingSortsByLateDaysDesc() {
        when(evalMapper.selectDeliveredOrders(any(), any(), isNull())).thenReturn(List.of(
                order(1L, LocalDate.of(2026, 12, 10), at(2026, 12, 12, 8)),
                order(2L, LocalDate.of(2026, 12, 10), at(2026, 12, 20, 8)),
                order(3L, LocalDate.of(2026, 12, 10), at(2026, 12, 9, 8))));

        SupplierEvalViews.Late late = service.late(90, 10);

        assertEquals(2, late.items().size());
        assertEquals(2L, late.items().get(0).supplierId());
        assertEquals(10, late.items().get(0).lateDays());
        assertEquals(1L, late.items().get(1).supplierId());
        assertEquals(2, late.items().get(1).lateDays());
    }

    @Test
    void lateRankingRespectsLimit() {
        when(evalMapper.selectDeliveredOrders(any(), any(), isNull())).thenReturn(List.of(
                order(1L, LocalDate.of(2026, 12, 10), at(2026, 12, 12, 8)),
                order(2L, LocalDate.of(2026, 12, 10), at(2026, 12, 20, 8))));

        assertEquals(1, service.late(90, 1).items().size());
    }

    // ---------- 详情 ----------

    @Test
    void detailTruncatesOrdersAtFifty() {
        List<SupplierEvalRows.EvalOrderRow> rows = new ArrayList<>();
        for (int i = 0; i < 55; i++) {
            rows.add(order(1L, null, at(2026, 12, 1, 8)));
        }
        when(evalMapper.selectDeliveredOrders(any(), any(), any())).thenReturn(rows);

        SupplierEvalViews.Detail detail = service.detail(1L, 90);

        assertEquals(50, detail.orders().size());
        assertTrue(detail.ordersTruncated());
        assertEquals(55, detail.metrics().deliveredOrders());
    }

    @Test
    void detailMergesMonthsAndQuantities() {
        when(evalMapper.selectDeliveredOrders(any(), any(), any())).thenReturn(List.of(
                order(1L, LocalDate.of(2026, 11, 30), at(2026, 11, 28, 8)),
                order(1L, LocalDate.of(2026, 12, 10), at(2026, 12, 12, 8))));
        when(reconcileMapper.summarize(any(), any(), any(), isNull())).thenReturn(List.of(
                qty(1L, "甲", 60, 55, 5, 0, new BigDecimal("550.00"), 0)));
        when(evalMapper.selectMonthlyQuantities(any(), any(), any())).thenReturn(List.of(
                new SupplierEvalRows.MonthQtyRow("2026-11", 30, 30, 0, new BigDecimal("300.00")),
                new SupplierEvalRows.MonthQtyRow("2026-12", 30, 25, 5, new BigDecimal("250.00"))));

        SupplierEvalViews.Detail detail = service.detail(1L, 90);

        assertEquals(2, detail.months().size());
        assertEquals("2026-11", detail.months().get(0).month());
        assertEquals(1, detail.months().get(0).deliveredOrders());
        assertEquals(1, detail.months().get(0).onTimeOrders());
        assertEquals(new BigDecimal("0.00"), detail.months().get(0).rejectRate());
        assertEquals("2026-12", detail.months().get(1).month());
        assertEquals(1, detail.months().get(1).lateOrders());
        assertEquals(new BigDecimal("16.67"), detail.months().get(1).rejectRate());
        // 逐单保持 SQL 顺序（不再排序），准时/超期各自按自己的交期算
        assertEquals(2, detail.orders().size());
        assertFalse(detail.ordersTruncated());
        assertEquals(0, detail.orders().get(0).lateDays());
        assertEquals(2, detail.orders().get(1).lateDays());
    }

    @Test
    void detailTreatsZeroAsUnspecifiedSupplier() {
        when(evalMapper.selectDeliveredOrders(any(), any(), isNull())).thenReturn(List.of(
                order(null, LocalDate.of(2026, 12, 10), at(2026, 12, 11, 8))));

        SupplierEvalViews.Detail detail = service.detail(0L, 90);

        // 0 是「未指定供应商」的过滤值，详情必须归一成 null 才查得到那批单
        assertNull(detail.supplierId());
        assertEquals("未指定供应商", detail.name());
        assertEquals("", detail.code());
        assertEquals(1, detail.metrics().deliveredOrders());
        verify(evalMapper).selectDeliveredOrders(any(), any(), isNull());
        verify(reconcileMapper).summarize(any(), any(), isNull(), isNull());
    }

    // ---------- 构造 ----------

    private static SupplierEvalRows.EvalOrderRow order(Long supplierId, LocalDate expected, LocalDateTime arrived) {
        return new SupplierEvalRows.EvalOrderRow(1L, "RP20261201000001", supplierId,
                supplierId == null ? null : "供应商" + supplierId, ORDERED.atTime(9, 0), expected, arrived,
                40, 36, 4, new BigDecimal("360.00"));
    }

    private static SupplierReconcileRow qty(Long supplierId, String name, int arrived, int received, int rejected,
                                            int returned, BigDecimal amount, int missing) {
        return new SupplierReconcileRow(supplierId, name, arrived, received, rejected, returned,
                1, 1, 1, amount, null, null, missing);
    }

    private static LocalDateTime at(int year, int month, int day, int hour) {
        return LocalDateTime.of(year, month, day, hour, 0);
    }
}
