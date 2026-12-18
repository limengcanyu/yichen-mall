package com.yichen.mall.trade.service;

import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.RefundMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 管理端概览聚合：全量状态分布、交易额空值兜底、趋势补齐 7 天。
 */
@ExtendWith(MockitoExtension.class)
class DashboardServiceTest {

    @Mock
    private OrderMapper orderMapper;

    @Mock
    private RefundMapper refundMapper;

    @InjectMocks
    private DashboardService service;

    @Test
    @SuppressWarnings("unchecked")
    void aggregatesAllStatusesAndAmount() {
        when(orderMapper.countGroupByStatus()).thenReturn(List.of(
                row("status_val", 0, "order_count", 3L),
                row("status_val", 1, "order_count", 2L),
                row("status_val", 3, "order_count", 5L),
                row("status_val", 5, "order_count", 1L),
                row("status_val", 6, "order_count", 2L)));
        when(orderMapper.sumPaidAmount()).thenReturn(new BigDecimal("123.456"));
        when(refundMapper.countByStatus(0)).thenReturn(1L);
        when(orderMapper.countDailySince(any())).thenReturn(List.of());

        Map<String, Object> result = service.overview();

        assertEquals(13L, result.get("orderTotal"));
        assertEquals(2L, result.get("pendingShip"));
        assertEquals(1L, result.get("pendingRefund"));
        assertEquals(new BigDecimal("123.46"), result.get("salesAmount"));
        Map<String, Object> counts = (Map<String, Object>) result.get("statusCounts");
        assertEquals(3L, counts.get("0"));
        assertEquals(2L, counts.get("1"));
        assertEquals(0L, counts.get("2"));
        assertEquals(5L, counts.get("3"));
        assertEquals(0L, counts.get("4"));
        assertEquals(1L, counts.get("5"));
        assertEquals(2L, counts.get("6"));
    }

    @Test
    void nullAmountFallsBackToZero() {
        when(orderMapper.countGroupByStatus()).thenReturn(List.of());
        when(orderMapper.sumPaidAmount()).thenReturn(null);
        when(orderMapper.countDailySince(any())).thenReturn(List.of());

        Map<String, Object> result = service.overview();

        assertEquals(0L, result.get("orderTotal"));
        assertEquals(new BigDecimal("0.00"), result.get("salesAmount"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void trendFillsSevenDaysAndCountsToday() {
        LocalDate today = LocalDate.now();
        when(orderMapper.countGroupByStatus()).thenReturn(List.of());
        when(orderMapper.sumPaidAmount()).thenReturn(BigDecimal.ZERO);
        when(orderMapper.countDailySince(any())).thenReturn(List.of(
                row("day_key", Date.valueOf(today), "day_count", 4L)));

        List<Map<String, Object>> trend = (List<Map<String, Object>>) service.overview().get("trend");

        assertEquals(DashboardService.TREND_DAYS, trend.size());
        Map<String, Object> last = trend.get(trend.size() - 1);
        assertEquals(today.toString(), last.get("date"));
        assertEquals(4L, last.get("count"));
        assertEquals(0L, trend.get(0).get("count"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void trendIgnoresDaysOutsideWindow() {
        LocalDate today = LocalDate.now();
        when(orderMapper.countGroupByStatus()).thenReturn(List.of());
        when(orderMapper.sumPaidAmount()).thenReturn(BigDecimal.ZERO);
        when(orderMapper.countDailySince(any())).thenReturn(List.of(
                row("day_key", Date.valueOf(today.minusDays(30)), "day_count", 9L),
                row("day_key", Date.valueOf(today.minusDays(1)), "day_count", 2L)));

        List<Map<String, Object>> trend = (List<Map<String, Object>>) service.overview().get("trend");

        assertEquals(7, trend.size());
        long total = trend.stream().mapToLong(item -> (Long) item.get("count")).sum();
        assertEquals(2L, total);
        assertFalse(trend.stream().anyMatch(item -> ((Long) item.get("count")) == 9L));
        assertTrue(trend.stream().anyMatch(item -> ((Long) item.get("count")) == 2L));
    }

    private static Map<String, Object> row(String k1, Object v1, String k2, Object v2) {
        Map<String, Object> map = new HashMap<>();
        map.put(k1, v1);
        map.put(k2, v2);
        return map;
    }
}
