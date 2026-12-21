package com.yichen.mall.dashboard.service;

import com.yichen.mall.dashboard.dto.DashboardOverview;
import com.yichen.mall.member.mapper.MemberMapper;
import com.yichen.mall.product.mapper.FavoriteMapper;
import com.yichen.mall.product.mapper.FootprintMapper;
import com.yichen.mall.comment.mapper.CommentMapper;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.RefundMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 运营看板聚合：区间归一、GMV/净额/退款率、除零兜底、环比、趋势补齐、热销低库存映射、待办与一期字段兼容。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DashboardServiceTest {

    @Mock
    private OrderMapper orderMapper;

    @Mock
    private OrderItemMapper orderItemMapper;

    @Mock
    private RefundMapper refundMapper;

    @Mock
    private MemberMapper memberMapper;

    @Mock
    private FavoriteMapper favoriteMapper;

    @Mock
    private FootprintMapper footprintMapper;

    @Mock
    private SkuMapper skuMapper;

    @Mock
    private CommentMapper commentMapper;

    private DashboardService service;

    @BeforeEach
    void setUp() {
        service = new DashboardService(orderMapper, orderItemMapper, refundMapper, memberMapper,
                favoriteMapper, footprintMapper, skuMapper, commentMapper, 10);
        when(orderMapper.sumPayAmountBetween(any(), any())).thenReturn(BigDecimal.ZERO);
        when(orderMapper.countCreatedBetween(any(), any())).thenReturn(0L);
        when(orderMapper.countPaidBetween(any(), any())).thenReturn(0L);
        when(orderMapper.countDailyPaidBetween(any(), any())).thenReturn(List.of());
        when(orderMapper.countGroupByStatus()).thenReturn(List.of());
        when(orderMapper.sumPaidAmount()).thenReturn(BigDecimal.ZERO);
        when(refundMapper.sumRefundedBetween(any(), any())).thenReturn(BigDecimal.ZERO);
        when(refundMapper.countByStatus(anyInt())).thenReturn(0L);
        when(orderItemMapper.selectHotProducts(any(), any(), anyInt())).thenReturn(List.of());
        when(skuMapper.selectLowStock(anyInt(), anyInt())).thenReturn(List.of());
        when(skuMapper.countLowStock(anyInt())).thenReturn(0L);
        when(memberMapper.countCreatedBetween(any(), any())).thenReturn(0L);
        when(favoriteMapper.countCreatedBetween(any(), any())).thenReturn(0L);
        when(footprintMapper.countDistinctUsersBetween(any(), any())).thenReturn(0L);
    }

    @Test
    void defaultRangeIsSevenDaysEndingToday() {
        DashboardOverview overview = service.overview(null);

        assertEquals(7, overview.range().days());
        assertEquals("近 7 天", overview.range().label());
        assertEquals(LocalDate.now().toString(), overview.range().endDate());
        assertEquals(LocalDate.now().minusDays(6).toString(), overview.range().startDate());
        assertEquals(7, overview.trend().size());
    }

    @Test
    void rangeOnlyAcceptsOneSevenThirty() {
        assertEquals(1, service.overview(1).range().days());
        assertEquals("今天", service.overview(1).range().label());
        assertEquals(30, service.overview(30).range().days());
        assertEquals("近 30 天", service.overview(30).range().label());
        assertEquals(1, service.overview(1).trend().size());
        assertEquals(30, service.overview(30).trend().size());
        // 非法值回落 7，不报错（与 M21 sort 未知值回落一致）
        assertEquals(7, service.overview(5).range().days());
        assertEquals(7, service.overview(0).range().days());
        assertEquals(7, service.overview(31).range().days());
        assertEquals(7, service.overview(-1).range().days());
    }

    @Test
    void gmvIncludesRefundedOrdersAndNetGmvDeductsRefund() {
        // 第一次调用是本期，第二次是上一等长区间
        when(orderMapper.sumPayAmountBetween(any(), any()))
                .thenReturn(new BigDecimal("1000.00"), new BigDecimal("800.00"));
        when(refundMapper.sumRefundedBetween(any(), any()))
                .thenReturn(new BigDecimal("100.00"), new BigDecimal("50.00"));

        DashboardOverview overview = service.overview(7);

        assertEquals(new BigDecimal("1000.00"), overview.metrics().gmv());
        assertEquals(new BigDecimal("900.00"), overview.metrics().netGmv());
        assertEquals(new BigDecimal("100.00"), overview.metrics().refundAmount());
        assertEquals(new BigDecimal("10.0"), overview.metrics().refundRate());
        assertEquals(new BigDecimal("800.00"), overview.prev().gmv());
        // 本期 GMV 1000 / 净额 900，对上期 800 / 750
        assertEquals(new BigDecimal("25.0"), overview.metrics().compare().gmv());
        assertEquals(new BigDecimal("20.0"), overview.metrics().compare().netGmv());
    }

    @Test
    void payRateAndAovUsePeriodCounts() {
        when(orderMapper.sumPayAmountBetween(any(), any())).thenReturn(new BigDecimal("100.00"));
        when(orderMapper.countCreatedBetween(any(), any())).thenReturn(10L, 4L);
        when(orderMapper.countPaidBetween(any(), any())).thenReturn(5L, 2L);

        DashboardOverview overview = service.overview(7);

        assertEquals(new BigDecimal("50.0"), overview.metrics().payRate());
        assertEquals(new BigDecimal("20.00"), overview.metrics().aov());
        // 付款单 5 对上期 2 = +150.0%；客单价 20 对上期 50 = -60.0%
        assertEquals(new BigDecimal("150.0"), overview.metrics().compare().paidOrders());
        assertEquals(new BigDecimal("-60.0"), overview.metrics().compare().aov());
    }

    @Test
    void zeroDenominatorsFallBackToZeroAndNullCompare() {
        DashboardOverview overview = service.overview(7);

        assertEquals(new BigDecimal("0.00"), overview.metrics().gmv());
        assertEquals(new BigDecimal("0.00"), overview.metrics().netGmv());
        assertEquals(new BigDecimal("0.00"), overview.metrics().aov());
        assertEquals(new BigDecimal("0.0"), overview.metrics().payRate());
        assertEquals(new BigDecimal("0.0"), overview.metrics().refundRate());
        assertNull(overview.metrics().compare().gmv());
        assertNull(overview.metrics().compare().paidOrders());
        assertNull(overview.metrics().compare().aov());
    }

    @Test
    void trendFillsEveryDayAndUsesPayDate() {
        LocalDate today = LocalDate.now();
        when(orderMapper.countDailyPaidBetween(any(), any())).thenReturn(List.of(
                row("day_key", Date.valueOf(today), "order_count", 4L, "pay_sum", new BigDecimal("400.00")),
                row("day_key", Date.valueOf(today.minusDays(1)), "order_count", 2L,
                        "pay_sum", new BigDecimal("120.50"))));

        List<DashboardOverview.TrendPoint> trend = service.overview(7).trend();

        assertEquals(7, trend.size());
        DashboardOverview.TrendPoint last = trend.get(6);
        assertEquals(today.toString(), last.date());
        assertEquals(4L, last.orders());
        assertEquals(new BigDecimal("400.00"), last.gmv());
        assertEquals(2L, trend.get(5).orders());
        assertEquals(new BigDecimal("120.50"), trend.get(5).gmv());
        assertEquals(0L, trend.get(0).orders());
    }

    @Test
    void trendIgnoresDaysOutsideWindow() {
        LocalDate today = LocalDate.now();
        when(orderMapper.countDailyPaidBetween(any(), any())).thenReturn(List.of(
                row("day_key", Date.valueOf(today.minusDays(30)), "order_count", 9L,
                        "pay_sum", new BigDecimal("900.00")),
                row("day_key", Date.valueOf(today.minusDays(1)), "order_count", 2L,
                        "pay_sum", new BigDecimal("20.00"))));

        List<DashboardOverview.TrendPoint> trend = service.overview(7).trend();

        assertEquals(2L, trend.stream().mapToLong(DashboardOverview.TrendPoint::orders).sum());
        assertFalse(trend.stream().anyMatch(point -> point.orders() == 9L));
        assertTrue(trend.stream().anyMatch(point -> point.orders() == 2L));
    }

    @Test
    void hotProductsKeepAggregatedRows() {
        when(orderItemMapper.selectHotProducts(any(), any(), anyInt())).thenReturn(List.of(
                row("spu_id", 100L, "spu_name", "易宸手冲咖啡壶", "qty", 23L,
                        "amount", new BigDecimal("2068.00"))));

        List<DashboardOverview.HotProduct> hot = service.overview(7).hotProducts();

        assertEquals(1, hot.size());
        assertEquals(100L, hot.get(0).spuId());
        assertEquals("易宸手冲咖啡壶", hot.get(0).spuName());
        assertEquals(23L, hot.get(0).quantity());
        assertEquals(new BigDecimal("2068.00"), hot.get(0).amount());
    }

    @Test
    void lowStockUsesAvailableStockAndCountsTotal() {
        when(skuMapper.selectLowStock(10, 10)).thenReturn(List.of(
                row("id", 1L, "sku_name", "米白 / 500ml", "stock", 5,
                        "locked_stock", 2, "spu_name", "易宸手冲咖啡壶")));
        when(skuMapper.countLowStock(10)).thenReturn(4L);

        DashboardOverview overview = service.overview(7);

        assertEquals(1, overview.lowStock().size());
        assertEquals(3, overview.lowStock().get(0).available());
        assertEquals(2, overview.lowStock().get(0).locked());
        assertEquals("米白 / 500ml", overview.lowStock().get(0).skuName());
        assertEquals(4L, overview.todos().lowStockCount());
    }

    @Test
    void negativeThresholdDisablesLowStock() {
        DashboardService disabled = new DashboardService(orderMapper, orderItemMapper, refundMapper, memberMapper,
                favoriteMapper, footprintMapper, skuMapper, commentMapper, -1);

        DashboardOverview overview = disabled.overview(7);

        assertTrue(overview.lowStock().isEmpty());
        assertEquals(0L, overview.todos().lowStockCount());
        verify(skuMapper, never()).selectLowStock(anyInt(), anyInt());
        verify(skuMapper, never()).countLowStock(anyInt());
    }

    @Test
    void todosCombineOrderAndRefundAndStock() {
        when(orderMapper.countGroupByStatus()).thenReturn(List.of(
                row("status_val", 1, "order_count", 5L),
                row("status_val", 2, "order_count", 3L)));
        when(refundMapper.countByStatus(0)).thenReturn(2L);
        when(refundMapper.countByStatus(6)).thenReturn(1L);
        when(refundMapper.countByStatus(8)).thenReturn(3L);
        when(skuMapper.countLowStock(10)).thenReturn(4L);
        when(commentMapper.countPendingReply()).thenReturn(6L);

        DashboardOverview.Todos todos = service.overview(7).todos();

        assertEquals(5L, todos.pendingShip());
        assertEquals(2L, todos.pendingRefund());
        assertEquals(1L, todos.pendingReship());
        assertEquals(3L, todos.pendingDiffPay());
        assertEquals(6L, todos.pendingReplyComments());
        assertEquals(4L, todos.lowStockCount());
        // 三档待办各查一次，次数不能随区间变化
        verify(refundMapper, times(1)).countByStatus(0);
    }

    @Test
    void legacyFieldsStayCompatible() {
        when(orderMapper.countGroupByStatus()).thenReturn(List.of(
                row("status_val", 0, "order_count", 3L),
                row("status_val", 1, "order_count", 2L),
                row("status_val", 3, "order_count", 5L),
                row("status_val", 5, "order_count", 1L),
                row("status_val", 6, "order_count", 2L)));
        when(orderMapper.sumPaidAmount()).thenReturn(new BigDecimal("123.456"));

        DashboardOverview overview = service.overview(7);

        assertEquals(13L, overview.orderTotal());
        assertEquals(2L, overview.statusCounts().get("1"));
        assertEquals(0L, overview.statusCounts().get("2"));
        assertEquals(0L, overview.statusCounts().get("4"));
        assertEquals(new BigDecimal("123.46"), overview.salesAmount());
    }

    @Test
    void pctChangeHandlesZeroBase() {
        assertNull(DashboardService.pctChange(new BigDecimal("10"), BigDecimal.ZERO));
        assertNull(DashboardService.pctChange(new BigDecimal("10"), null));
        assertEquals(new BigDecimal("100.0"),
                DashboardService.pctChange(new BigDecimal("20"), new BigDecimal("10")));
        assertEquals(new BigDecimal("-50.0"),
                DashboardService.pctChange(new BigDecimal("5"), new BigDecimal("10")));
    }

    private static Map<String, Object> row(Object... pairs) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return map;
    }
}
