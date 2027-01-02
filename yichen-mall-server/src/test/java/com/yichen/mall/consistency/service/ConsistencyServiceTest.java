package com.yichen.mall.consistency.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.consistency.mapper.ConsistencyMapper;
import com.yichen.mall.consistency.dto.ConsistencyViews;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 巡检编排（M92）：全通过 / 有违规 / 单项失败不拖垮整轮 / 未知编码拒绝 / 阈值进描述。
 */
class ConsistencyServiceTest {

    private ConsistencyMapper mapper;

    private ConsistencyService service;

    @BeforeEach
    void setUp() {
        mapper = mock(ConsistencyMapper.class);
        // 阈值：关单 30 分钟 × 倍数 2 = 60；幂等占位 45 分钟
        service = new ConsistencyService(mapper, 2, 45, 30);
    }

    @Test
    void itemsCarryFifteenChecksInFixedOrder() {
        List<ConsistencyViews.ItemView> items = service.items();
        assertEquals(15, items.size());
        assertEquals("ORDER_REFUND_OVER", items.get(0).code());
        assertEquals("订单与售后", items.get(0).domainLabel());
        assertEquals("高", items.get(0).severityLabel());
        assertEquals("IDEMPOTENCY_STUCK", items.get(14).code());
        assertEquals("低", items.get(14).severityLabel());
    }

    @Test
    void thresholdsAreWrittenIntoDescription() {
        List<ConsistencyViews.ItemView> items = service.items();
        ConsistencyViews.ItemView timeout = items.stream()
                .filter(item -> "ORDER_TIMEOUT_LEAK".equals(item.code())).findFirst().orElseThrow();
        assertTrue(timeout.description().contains("60 分钟"),
                "关单阈值 30 × 倍数 2 = 60，页面不该自己算：" + timeout.description());

        ConsistencyViews.ItemView stuck = items.stream()
                .filter(item -> "IDEMPOTENCY_STUCK".equals(item.code())).findFirst().orElseThrow();
        assertTrue(stuck.description().contains("45 分钟"));
    }

    @Test
    void allPassedWhenNothingViolates() {
        when(mapper.count(anyString(), anyInt(), anyInt())).thenReturn(0L);

        ConsistencyViews.Report report = service.run(null);

        assertEquals(15, report.total());
        assertEquals(15, report.passed());
        assertEquals(0, report.violated());
        assertEquals(0, report.failed());
        assertTrue(report.items().stream().allMatch(item -> item.count() == 0L));
        assertTrue(report.items().stream().allMatch(item -> item.samples().isEmpty()),
                "通过时不查样本（少 15 次查询）");
        verify(mapper, never()).samples(anyString(), anyInt(), anyInt());
    }

    @Test
    void violatedItemBringsSamples() {
        when(mapper.count(eq("STOCK_NEGATIVE"), anyInt(), anyInt())).thenReturn(2L);
        when(mapper.count(eq("ORDER_REFUND_OVER"), anyInt(), anyInt())).thenReturn(0L);
        when(mapper.samples(eq("STOCK_NEGATIVE"), anyInt(), anyInt()))
                .thenReturn(List.of(Map.of("sku_no", "SP000001-0001", "stock", -3)));

        ConsistencyViews.Report report = service.run(List.of("stock_negative", "ORDER_REFUND_OVER"));

        assertEquals(2, report.total());
        assertEquals(1, report.violated());
        assertEquals(1, report.passed());
        // 结果按清单固定顺序返回（不受入参顺序影响），页面卡片不会随调用方抖动
        assertEquals("ORDER_REFUND_OVER", report.items().get(0).code());
        ConsistencyViews.CheckView stock = report.items().stream()
                .filter(item -> "STOCK_NEGATIVE".equals(item.code())).findFirst().orElseThrow();
        assertEquals("STOCK_NEGATIVE", stock.code(), "编码归一大写");
        assertTrue(stock.violated());
        assertEquals(2L, stock.count());
        assertEquals(1, stock.samples().size());
        assertFalse(report.items().get(0).violated());
    }

    @Test
    void failingItemDoesNotBreakTheRound() {
        when(mapper.count(eq("STOCK_NEGATIVE"), anyInt(), anyInt())).thenThrow(new IllegalStateException("boom"));
        when(mapper.count(eq("ORDER_REFUND_OVER"), anyInt(), anyInt())).thenReturn(1L);
        when(mapper.samples(eq("ORDER_REFUND_OVER"), anyInt(), anyInt())).thenReturn(List.of(Map.of("id", 1)));

        ConsistencyViews.Report report = service.run(null);

        assertEquals(15, report.total());
        assertEquals(1, report.failed());
        assertEquals(1, report.violated());
        assertEquals(13, report.passed());
        ConsistencyViews.CheckView broken = report.items().stream()
                .filter(item -> "STOCK_NEGATIVE".equals(item.code())).findFirst().orElseThrow();
        assertTrue(broken.failed());
        assertNull(broken.count(), "失败项不给 0，避免被当成通过");
        assertTrue(broken.error().contains("boom"));
        assertTrue(broken.samples().isEmpty());
    }

    @Test
    void unknownCodeIsRejectedWholesale() {
        BizException error = assertThrows(BizException.class, () -> service.run(List.of("STOCK_NEGATIVE", "NOPE")));
        assertEquals("未知检查项：NOPE", error.getMessage());
        verify(mapper, never()).count(anyString(), anyInt(), anyInt());
    }

    @Test
    void blankCodesMeanRunAll() {
        when(mapper.count(anyString(), anyInt(), anyInt())).thenReturn(0L);
        assertEquals(15, service.run(List.of("  ", "")).total());
    }

    @Test
    void duplicatesAndCaseCollapse() {
        when(mapper.count(anyString(), anyInt(), anyInt())).thenReturn(0L);
        ConsistencyViews.Report report = service.run(List.of("stock_negative", "STOCK_NEGATIVE", "Stock_Negative"));
        assertEquals(1, report.total());
        assertEquals("STOCK_NEGATIVE", report.items().get(0).code());
    }

    @Test
    void violatedCountIsItemCountNotRowCount() {
        when(mapper.count(anyString(), anyInt(), anyInt())).thenReturn(0L);
        when(mapper.count(eq("STOCK_NEGATIVE"), anyInt(), anyInt())).thenReturn(99L);
        // 99 行违规但只有 1 项异常：台账的「影响数」记项数，行数在页面上
        assertEquals(1, service.violatedCount());
    }

    @Test
    void reportCarriesTimestampAndElapsed() {
        when(mapper.count(anyString(), anyInt(), anyInt())).thenReturn(0L);
        ConsistencyViews.Report report = service.run(List.of("STOCK_NEGATIVE"));
        assertNotNull(report.ranAt());
        assertTrue(report.elapsedMs() >= 0);
    }
}
