package com.yichen.mall.discount.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.discount.dto.DiscountRows;
import com.yichen.mall.discount.dto.DiscountViews;
import com.yichen.mall.discount.mapper.DiscountQueryMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 价格与让利复盘（M68）：窗口归一、四层求和、让利率分母、无让利单基准、趋势补零、来源排行
 * （含券名兜底与积分单行）、叠加分桶补空、limit 越界报错。
 *
 * <p>金额断言一律带 2 位 scale（{@code HALF_UP}），空值断言用 {@code assertNull} 而不是
 * 与 {@code 0.00} 比较 —— 「空 ≠ 0」是本版的口径基线。
 */
class DiscountServiceTest {

    private DiscountQueryMapper queryMapper;

    private DiscountService service;

    @BeforeEach
    void setUp() {
        queryMapper = mock(DiscountQueryMapper.class);
        service = new DiscountService(queryMapper);
    }

    @Test
    void normalizeDaysOnlyAcceptsSevenThirtyNinety() {
        assertEquals(30, DiscountService.normalizeDays(null));
        assertEquals(30, DiscountService.normalizeDays("  "));
        assertEquals(7, DiscountService.normalizeDays("7"));
        assertEquals(30, DiscountService.normalizeDays(" 30 "));
        assertEquals(90, DiscountService.normalizeDays("90"));
        assertEquals(30, DiscountService.normalizeDays("45"));
        assertEquals(30, DiscountService.normalizeDays("abc"));
        assertEquals(30, DiscountService.normalizeDays("-7"));
    }

    @Test
    void normalizeTypeFallsBackToPromotion() {
        assertEquals("promotion", DiscountService.normalizeType(null));
        assertEquals("promotion", DiscountService.normalizeType(""));
        assertEquals("coupon", DiscountService.normalizeType("coupon"));
        assertEquals("flash", DiscountService.normalizeType(" flash "));
        assertEquals("point", DiscountService.normalizeType("point"));
        assertEquals("promotion", DiscountService.normalizeType("unknown"));
    }

    @Test
    void normalizeLimitFallsBackForNonNumericAndRejectsOutOfRange() {
        assertEquals(10, DiscountService.normalizeLimit(null));
        assertEquals(10, DiscountService.normalizeLimit("abc"));
        assertEquals(1, DiscountService.normalizeLimit("1"));
        assertEquals(20, DiscountService.normalizeLimit("20"));
        BizException low = assertThrows(BizException.class, () -> DiscountService.normalizeLimit("0"));
        assertEquals("排行条数只能是 1~20 条", low.getMessage());
        BizException high = assertThrows(BizException.class, () -> DiscountService.normalizeLimit("21"));
        assertEquals("排行条数只能是 1~20 条", high.getMessage());
    }

    @Test
    void layerLabelOfZeroIsNoDiscount() {
        assertEquals("无让利", DiscountService.layerLabel(0));
        assertEquals("1 层", DiscountService.layerLabel(1));
        assertEquals("4 层", DiscountService.layerLabel(4));
    }

    @Test
    void summarySumsFourLayersAndUsesOriginalAmountAsRateDenominator() {
        stubWindow(orderAgg(), lineAgg(), baseAgg());
        DiscountViews.Summary summary = service.summary("30");

        assertEquals(30, summary.days());
        assertEquals("近 30 天", summary.label());
        assertEquals(42, summary.orderCount());
        assertEquals(new BigDecimal("32800.00"), summary.originalAmount());
        assertEquals(new BigDecimal("30100.00"), summary.goodsAmount());
        assertEquals(new BigDecimal("2700.00"), summary.flashAmount());
        assertEquals(new BigDecimal("5460.00"), summary.discountAmount());
        // 5460 / 32800 = 16.646...，分母若换成成交额 30100 会得到 18.14，这句是分母口径的守门断言
        assertEquals(new BigDecimal("16.65"), summary.discountRate());
        assertEquals(new BigDecimal("26890.00"), summary.netPayAmount());
        assertEquals(new BigDecimal("640.24"), summary.aov());
        assertEquals(31, summary.discountOrderCount());
        assertEquals(new BigDecimal("73.81"), summary.discountOrderRate());
        assertEquals(11, summary.baseOrderCount());
        assertEquals(new BigDecimal("480.00"), summary.baseAov());
        // (30100 − 5280) / 31 = 800.645...；lift = (800.65 − 480) / 480 = 66.80
        assertEquals(new BigDecimal("800.65"), summary.goodsAov());
        assertEquals(new BigDecimal("66.80"), summary.liftRate());
    }

    @Test
    void summaryOfEmptyWindowKeepsAmountsZeroAndRatesNull() {
        stubWindow(DiscountRows.OrderAgg.empty(), DiscountRows.LineAgg.empty(), DiscountRows.BaseAgg.empty());
        DiscountViews.Summary summary = service.summary(null);

        assertEquals(30, summary.days());
        assertEquals(0, summary.orderCount());
        assertEquals(new BigDecimal("0.00"), summary.discountAmount());
        assertEquals(new BigDecimal("0.00"), summary.goodsAmount());
        assertNull(summary.discountRate());
        assertNull(summary.aov());
        assertNull(summary.discountOrderRate());
        assertNull(summary.baseAov());
        assertNull(summary.goodsAov());
        assertNull(summary.liftRate());
    }

    @Test
    void summaryWithoutBaseOrdersLeavesLiftNull() {
        stubWindow(new DiscountRows.OrderAgg(9, new BigDecimal("9000.00"), new BigDecimal("600.00"),
                        new BigDecimal("300.00"), new BigDecimal("60.00"), new BigDecimal("0.00"),
                        new BigDecimal("8040.00"), new BigDecimal("8040.00"), 4, 2, 1,
                        new BigDecimal("1000.00")),
                new DiscountRows.LineAgg(new BigDecimal("9900.00"), new BigDecimal("900.00")),
                new DiscountRows.BaseAgg(0, null));
        DiscountViews.Summary summary = service.summary("7");

        assertEquals(7, summary.days());
        assertEquals(9, summary.discountOrderCount());
        assertEquals(new BigDecimal("100.00"), summary.discountOrderRate());
        assertNull(summary.baseAov());
        assertNull(summary.liftRate());
        assertNotNull(summary.goodsAov());
    }

    @Test
    void trendAlwaysReturnsDaysPointsInAscendingOrder() {
        LocalDate today = LocalDate.now();
        when(queryMapper.dailyOrderBetween(any(), any())).thenReturn(List.of(
                new DiscountRows.DayOrder(today.toString(), 3, new BigDecimal("2400.00"),
                        new BigDecimal("300.00"), BigDecimal.ZERO, BigDecimal.ZERO,
                        new BigDecimal("2100.00"), new BigDecimal("2100.00"))));
        when(queryMapper.dailyLineBetween(any(), any())).thenReturn(List.of(
                new DiscountRows.DayLine(today.toString(), new BigDecimal("2500.00"), new BigDecimal("100.00"))));

        DiscountViews.Trend trend = service.trend("7");

        assertEquals(7, trend.days());
        assertEquals(7, trend.points().size());
        assertEquals(today.minusDays(6).toString(), trend.points().get(0).date());
        assertEquals(today.toString(), trend.points().get(6).date());
        assertNull(trend.points().get(0).discountRate());
        assertEquals(0, trend.points().get(0).orderCount());
        DiscountViews.Point last = trend.points().get(6);
        assertEquals(3, last.orderCount());
        assertEquals(new BigDecimal("2500.00"), last.originalAmount());
        assertEquals(new BigDecimal("400.00"), last.discountAmount());
        assertEquals(new BigDecimal("16.00"), last.discountRate());
    }

    @Test
    void sourcesOfPromotionKeepsOrderAndComputesShareAndLift() {
        stubWindow(orderAgg(), lineAgg(), baseAgg());
        when(queryMapper.sourcePromotions(any(), any(), anyInt())).thenReturn(List.of(
                new DiscountRows.SourceRow(1L, "演示满减", 18, new BigDecimal("1440.00"), new BigDecimal("14760.00")),
                new DiscountRows.SourceRow(2L, "满 200 减 30", 4, new BigDecimal("160.00"), new BigDecimal("1600.00"))));

        DiscountViews.Sources sources = service.sources(null, "30", "5");

        assertEquals("promotion", sources.type());
        assertEquals(5, sources.limit());
        assertEquals(new BigDecimal("1600.00"), sources.totalAmount());
        assertEquals(2, sources.items().size());
        DiscountViews.Item first = sources.items().get(0);
        assertEquals(1L, first.id());
        assertEquals("演示满减", first.name());
        assertEquals(new BigDecimal("90.00"), first.share());
        assertEquals(new BigDecimal("820.00"), first.goodsAov());
        assertEquals(new BigDecimal("70.83"), first.liftRate());
    }

    @Test
    void sourcesOfCouponFallsBackWhenTemplateNameMissing() {
        stubWindow(orderAgg(), lineAgg(), baseAgg());
        when(queryMapper.sourceCoupons(any(), any(), anyInt())).thenReturn(List.of(
                new DiscountRows.SourceRow(7L, null, 3, new BigDecimal("300.00"), new BigDecimal("3000.00"))));

        DiscountViews.Sources sources = service.sources("coupon", "90", "10");

        assertEquals("coupon", sources.type());
        assertEquals(new BigDecimal("900.00"), sources.totalAmount());
        assertEquals("优惠券#7", sources.items().get(0).name());
        assertEquals(new BigDecimal("33.33"), sources.items().get(0).share());
    }

    @Test
    void sourcesOfFlashUsesLineAggTotal() {
        stubWindow(orderAgg(), lineAgg(), baseAgg());
        when(queryMapper.sourceFlash(any(), any(), anyInt())).thenReturn(List.of(
                new DiscountRows.SourceRow(3L, "冬季特惠", 6, new BigDecimal("1800.00"), new BigDecimal("7200.00"))));

        DiscountViews.Sources sources = service.sources("flash", "30", "10");

        assertEquals(new BigDecimal("2700.00"), sources.totalAmount());
        assertEquals(new BigDecimal("66.67"), sources.items().get(0).share());
        // goodsAov = 7200 / 6 = 1200.00，相对 480.00 基准提升 150.00%
        assertEquals(new BigDecimal("150.00"), sources.items().get(0).liftRate());
    }

    @Test
    void sourcesOfPointReturnsSingleRowWithoutActivityId() {
        stubWindow(orderAgg(), lineAgg(), baseAgg());

        DiscountViews.Sources sources = service.sources("point", "30", "10");

        assertEquals("point", sources.type());
        assertEquals(new BigDecimal("260.00"), sources.totalAmount());
        assertEquals(1, sources.items().size());
        DiscountViews.Item item = sources.items().get(0);
        assertNull(item.id());
        assertEquals("积分抵扣", item.name());
        assertEquals(5, item.orderCount());
        assertEquals(new BigDecimal("100.00"), item.share());
        assertEquals(new BigDecimal("770.00"), item.goodsAov());
    }

    @Test
    void stackingFillsMissingBucketsAndSumsToTotal() {
        when(queryMapper.layerAggBetween(any(), any())).thenReturn(List.of(
                new DiscountRows.LayerRow(0, 11, new BigDecimal("0.00")),
                new DiscountRows.LayerRow(1, 21, new BigDecimal("2100.00")),
                new DiscountRows.LayerRow(2, 7, new BigDecimal("3360.00"))));

        DiscountViews.Stacking stacking = service.stacking("30");

        assertEquals(39, stacking.orderCount());
        assertEquals(5, stacking.buckets().size());
        assertEquals("无让利", stacking.buckets().get(0).label());
        assertEquals(11, stacking.buckets().get(0).orderCount());
        assertEquals(new BigDecimal("28.21"), stacking.buckets().get(0).rate());
        assertEquals(0, stacking.buckets().get(3).orderCount());
        assertEquals(new BigDecimal("0.00"), stacking.buckets().get(3).discountAmount());
        assertEquals(new BigDecimal("17.95"), stacking.buckets().get(2).rate());
    }

    @Test
    void stackingOfEmptyWindowReturnsFiveZeroBuckets() {
        when(queryMapper.layerAggBetween(any(), any())).thenReturn(List.of());

        DiscountViews.Stacking stacking = service.stacking(null);

        assertEquals(0, stacking.orderCount());
        assertEquals(5, stacking.buckets().size());
        assertEquals(0, stacking.buckets().get(1).orderCount());
        assertEquals(new BigDecimal("0.00"), stacking.buckets().get(1).discountAmount());
        assertNull(stacking.buckets().get(1).rate());
    }

    @Test
    void nameOfFallsBackByTypeAndIdPresence() {
        assertEquals("优惠券#12", DiscountService.nameOf(new DiscountRows.SourceRow(12L, "  ", 1, null, null), "coupon"));
        assertEquals("限时折扣#3", DiscountService.nameOf(new DiscountRows.SourceRow(3L, null, 1, null, null), "flash"));
        assertEquals("满减活动#5", DiscountService.nameOf(new DiscountRows.SourceRow(5L, null, 1, null, null), "promotion"));
        assertEquals("限时折扣", DiscountService.nameOf(new DiscountRows.SourceRow(null, null, 1, null, null), "flash"));
        assertEquals("原有名字", DiscountService.nameOf(new DiscountRows.SourceRow(1L, "原有名字", 1, null, null), "promotion"));
    }

    private void stubWindow(DiscountRows.OrderAgg orderAgg, DiscountRows.LineAgg lineAgg, DiscountRows.BaseAgg baseAgg) {
        when(queryMapper.orderAggBetween(any(), any())).thenReturn(orderAgg);
        when(queryMapper.lineAggBetween(any(), any())).thenReturn(lineAgg);
        when(queryMapper.baseAggBetween(any(), any())).thenReturn(baseAgg);
    }

    private DiscountRows.OrderAgg orderAgg() {
        return new DiscountRows.OrderAgg(42, new BigDecimal("30100.00"), new BigDecimal("1600.00"),
                new BigDecimal("900.00"), new BigDecimal("260.00"), new BigDecimal("0.00"),
                new BigDecimal("27340.00"), new BigDecimal("26890.00"), 18, 7, 5,
                new BigDecimal("3850.00"));
    }

    private DiscountRows.LineAgg lineAgg() {
        return new DiscountRows.LineAgg(new BigDecimal("32800.00"), new BigDecimal("2700.00"));
    }

    private DiscountRows.BaseAgg baseAgg() {
        return new DiscountRows.BaseAgg(11, new BigDecimal("5280.00"));
    }
}
