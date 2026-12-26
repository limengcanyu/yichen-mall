package com.yichen.mall.inventory.service;

import com.yichen.mall.inventory.dto.InventoryTurnoverViews;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.trade.dto.InventoryTurnoverRows;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 库存周转与呆滞分析（M66）：区间归一与左闭右开、状态五分支短路、金额「空 ≠ 0」传播、
 * 排行排序与条数归一、单 SKU 月销补零。
 *
 * <p>SQL 本身（按 {@code pay_time} 圈单再关联明细、按月分组）在第 42 套 e2e 里跑真实库验证，
 * 这里只钉服务层的算术与参数下传。
 */
class InventoryTurnoverServiceTest {

    private SkuMapper skuMapper;

    private SpuMapper spuMapper;

    private OrderItemMapper orderItemMapper;

    private InventoryTurnoverService service;

    @BeforeEach
    void setUp() {
        skuMapper = mock(SkuMapper.class);
        spuMapper = mock(SpuMapper.class);
        orderItemMapper = mock(OrderItemMapper.class);
        service = new InventoryTurnoverService(skuMapper, spuMapper, orderItemMapper, 60, 180);
    }

    @Test
    void summaryDefaultsToNinetyDaysWithHalfOpenRange() {
        when(skuMapper.selectList(any())).thenReturn(List.of());
        when(orderItemMapper.soldQtyBySku(any(), any())).thenReturn(List.of());

        InventoryTurnoverViews.Summary summary = service.summary(null);

        assertEquals(90, summary.days());
        assertEquals("近 90 天", summary.label());
        ArgumentCaptor<LocalDateTime> from = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> to = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(orderItemMapper).soldQtyBySku(from.capture(), to.capture());
        LocalDateTime end = LocalDate.now().plusDays(1).atStartOfDay();
        assertEquals(end, to.getValue());
        assertEquals(end.minusDays(90), from.getValue());
        assertEquals(end.toLocalDate().toString(), summary.to());
    }

    @Test
    void summaryRebuildsTotalsAndKeepsMissingCostAsNull() {
        when(skuMapper.selectList(any())).thenReturn(List.of(
                sku(1L, "SP1-01", 10, 2, "12.50", 100L),
                sku(2L, "SP1-02", 5, 0, null, 100L)));
        when(spuMapper.selectList(any())).thenReturn(List.of(spu(100L, "易宸手机")));
        when(orderItemMapper.soldQtyBySku(any(), any())).thenReturn(List.of(
                new InventoryTurnoverRows.SkuSold(1L, 20L)));

        InventoryTurnoverViews.Summary summary = service.summary("30");

        assertEquals(30, summary.days());
        assertEquals(2, summary.skuCount());
        assertEquals(15L, summary.stockQty());
        assertEquals(2L, summary.lockedQty());
        assertEquals(20L, summary.soldQty());
        assertEquals(1, summary.missingCostCount());
        assertNull(summary.stockAmount());
        assertEquals(5, summary.states().size());
        int counted = 0;
        for (InventoryTurnoverViews.StateBucket bucket : summary.states()) {
            counted += bucket.skuCount();
        }
        assertEquals(summary.skuCount(), counted);
    }

    @Test
    void summarySumsAmountWhenAllPriced() {
        when(skuMapper.selectList(any())).thenReturn(List.of(
                sku(1L, "SP1-01", 10, 0, "12.50", 100L),
                sku(2L, "SP1-02", 4, 0, "5.00", 100L)));
        when(spuMapper.selectList(any())).thenReturn(List.of(spu(100L, "易宸手机")));
        when(orderItemMapper.soldQtyBySku(any(), any())).thenReturn(List.of());

        InventoryTurnoverViews.Summary summary = service.summary("30");

        assertEquals(new BigDecimal("145.00"), summary.stockAmount());
        assertEquals(0, summary.missingCostCount());
        // 无销量时整体周转天数为 null
        assertNull(summary.turnoverDays());
    }

    @Test
    void zeroStockWithMissingCostIsNotCountedAsMissing() {
        when(skuMapper.selectList(any())).thenReturn(List.of(sku(1L, "SP1-01", 0, 0, null, 100L)));
        when(spuMapper.selectList(any())).thenReturn(List.of(spu(100L, "易宸手机")));
        when(orderItemMapper.soldQtyBySku(any(), any())).thenReturn(List.of());

        InventoryTurnoverViews.Summary summary = service.summary("30");

        assertEquals(0, summary.missingCostCount());
        assertEquals(new BigDecimal("0.00"), summary.stockAmount());
        assertEquals("EMPTY", summary.states().get(4).state());
        assertEquals(1, summary.states().get(4).skuCount());
    }

    @Test
    void stateShortCircuitsFromEmptyToNormal() {
        assertEquals("EMPTY", service.stateOf(0, 0, null));
        // 有库存但零销量：即便传入周转天数也优先判零动销
        assertEquals("ZERO", service.stateOf(10, 0, null));
        assertEquals("DEAD", service.stateOf(10, 1, new BigDecimal("180.1")));
        assertEquals("SLOW", service.stateOf(10, 1, new BigDecimal("60.1")));
        assertEquals("NORMAL", service.stateOf(10, 100, new BigDecimal("30.0")));
        // 边界值：正好等于阈值不算慢销 / 呆滞
        assertEquals("SLOW", service.stateOf(10, 1, new BigDecimal("180.0")));
        assertEquals("NORMAL", service.stateOf(10, 1, new BigDecimal("60.0")));
    }

    @Test
    void turnoverNeedsBothStockAndSales() {
        assertNull(InventoryTurnoverService.turnoverOf(0, 10, 30));
        assertNull(InventoryTurnoverService.turnoverOf(10, 0, 30));
        assertNull(InventoryTurnoverService.turnoverOf(10, 10, 0));
        // 库存 30、30 天卖 3 件 → 日均 0.1 → 周转 300 天
        assertEquals(new BigDecimal("300.0"), InventoryTurnoverService.turnoverOf(30, 3, 30));
    }

    @Test
    void dailyAvgRoundsToFourDecimals() {
        assertEquals(new BigDecimal("0.0333"), InventoryTurnoverService.dailyAvgOf(1, 30));
        assertEquals(new BigDecimal("0.0000"), InventoryTurnoverService.dailyAvgOf(0, 30));
        assertEquals(new BigDecimal("0.0000"), InventoryTurnoverService.dailyAvgOf(5, 0));
    }

    @Test
    void amountIsZeroForEmptyStockAndNullWhenCostMissing() {
        assertEquals(new BigDecimal("0.00"), InventoryTurnoverService.amountOf(0, null));
        assertEquals(new BigDecimal("0.00"), InventoryTurnoverService.amountOf(0, new BigDecimal("9.99")));
        assertNull(InventoryTurnoverService.amountOf(3, null));
        assertEquals(new BigDecimal("29.97"), InventoryTurnoverService.amountOf(3, new BigDecimal("9.99")));
    }

    @Test
    void normalizeDaysOnlyAcceptsThirtyNinetyOneEighty() {
        assertEquals(30, InventoryTurnoverService.normalizeDays("30"));
        assertEquals(180, InventoryTurnoverService.normalizeDays(" 180 "));
        assertEquals(90, InventoryTurnoverService.normalizeDays("45"));
        assertEquals(90, InventoryTurnoverService.normalizeDays("abc"));
        assertEquals(90, InventoryTurnoverService.normalizeDays(""));
        assertEquals(90, InventoryTurnoverService.normalizeDays("-30"));
    }

    @Test
    void skusFilterAndUnknownStateFallsBackToSlow() {
        when(skuMapper.selectList(any())).thenReturn(List.of(
                sku(1L, "SP1-01", 100, 0, "10.00", 100L),
                sku(2L, "SP1-02", 50, 0, "10.00", 100L)));
        when(spuMapper.selectList(any())).thenReturn(List.of(spu(100L, "易宸手机")));
        when(orderItemMapper.soldQtyBySku(any(), any())).thenReturn(List.of());

        InventoryTurnoverViews.RankingView view = service.skus("30", "nope", "20");

        assertEquals("slow", view.state());
        // 两张都是零动销，slow 过滤后应为空；用 all 才能看到两行
        assertTrue(view.items().isEmpty());
        InventoryTurnoverViews.RankingView all = service.skus("30", "all", "20");
        assertEquals(2, all.items().size());
        InventoryTurnoverViews.RankingView zero = service.skus("30", "ZERO", "20");
        assertEquals(2, zero.items().size());
    }

    @Test
    void skusSortsByAmountDescThenStockThenSkuIdWithNullAmountLast() {
        when(skuMapper.selectList(any())).thenReturn(List.of(
                sku(1L, "SP1-01", 100, 0, null, 100L),
                sku(2L, "SP1-02", 5, 0, "10.00", 100L),
                sku(3L, "SP1-03", 9, 0, "10.00", 100L),
                sku(4L, "SP1-04", 20, 0, "1.00", 100L)));
        when(spuMapper.selectList(any())).thenReturn(List.of(spu(100L, "易宸手机")));
        when(orderItemMapper.soldQtyBySku(any(), any())).thenReturn(List.of());

        InventoryTurnoverViews.RankingView view = service.skus("30", "all", "50");

        assertEquals(List.of(3L, 2L, 4L, 1L),
                view.items().stream().map(InventoryTurnoverViews.SkuRow::skuId).toList());
    }

    @Test
    void skusNormalizesLimitAndTruncates() {
        when(skuMapper.selectList(any())).thenReturn(List.of(
                sku(1L, "SP1-01", 10, 0, "1.00", 100L),
                sku(2L, "SP1-02", 20, 0, "1.00", 100L),
                sku(3L, "SP1-03", 30, 0, "1.00", 100L)));
        when(spuMapper.selectList(any())).thenReturn(List.of(spu(100L, "易宸手机")));
        when(orderItemMapper.soldQtyBySku(any(), any())).thenReturn(List.of());

        assertEquals(20, service.skus("30", "all", "0").limit());
        assertEquals(20, service.skus("30", "all", "abc").limit());
        assertEquals(20, service.skus("30", "all", "999").limit());
        InventoryTurnoverViews.RankingView two = service.skus("30", "all", "2");
        assertEquals(2, two.limit());
        assertEquals(2, two.items().size());
    }

    @Test
    void skuHistoryPadsEmptyMonthsAndComputesTurnover() {
        when(orderItemMapper.soldQtyByMonth(any(), any(), any())).thenReturn(List.of(
                new InventoryTurnoverRows.MonthSold(monthKey(0), 12L)));
        // 周转用与排行同一个 90 天窗口的销量（不看 months）
        when(orderItemMapper.soldQtyBySku(any(), any())).thenReturn(List.of(
                new InventoryTurnoverRows.SkuSold(7L, 90L)));
        when(skuMapper.selectById(7L)).thenReturn(sku(7L, "SP1-07", 120, 1, "9.90", 100L));
        when(spuMapper.selectById(100L)).thenReturn(spu(100L, "易宸手机"));

        InventoryTurnoverViews.HistoryView view = service.skuHistory("7", "3", "90");

        assertEquals(3, view.months());
        assertEquals(3, view.points().size());
        assertEquals("SP1-07", view.skuNo());
        assertEquals("易宸手机", view.spuName());
        assertEquals(120, view.stock());
        assertEquals(monthKey(0), view.points().get(2).month());
        assertEquals(12L, view.points().get(2).soldQty());
        assertEquals(0L, view.points().get(0).soldQty());
        assertNotNull(view.turnoverDays());
        assertNotNull(view.state());
        assertNotNull(view.stateLabel());
    }

    @Test
    void skuHistoryToleratesMissingSku() {
        when(orderItemMapper.soldQtyByMonth(any(), any(), any())).thenReturn(List.of());

        InventoryTurnoverViews.HistoryView view = service.skuHistory("999", "abc", "abc");

        assertEquals(6, view.months());
        assertEquals(6, view.points().size());
        assertNull(view.skuNo());
        assertNull(view.state());
        assertNull(view.turnoverDays());
        assertEquals(0, view.stock());
    }

    @Test
    void skuHistoryWithoutIdSkipsQueries() {
        InventoryTurnoverViews.HistoryView view = service.skuHistory(null, "12", null);

        assertEquals(12, view.months());
        assertEquals(12, view.points().size());
        assertNull(view.skuId());
    }

    @Test
    void summaryUsesConfiguredThresholds() {
        InventoryTurnoverService strict = new InventoryTurnoverService(skuMapper, spuMapper,
                orderItemMapper, 10, 20);
        when(skuMapper.selectList(any())).thenReturn(List.of(sku(1L, "SP1-01", 30, 0, "1.00", 100L)));
        when(spuMapper.selectList(any())).thenReturn(List.of(spu(100L, "易宸手机")));
        when(orderItemMapper.soldQtyBySku(any(), any())).thenReturn(List.of(
                new InventoryTurnoverRows.SkuSold(1L, 30L)));

        // 30 天卖 30 件、库存 30 → 周转 30 天，在 slow=10/dead=20 下必为呆滞
        InventoryTurnoverViews.Summary summary = strict.summary("30");

        assertEquals(1, summary.deadCount());
        assertEquals("DEAD", summary.states().get(2).state());
    }

    private static Sku sku(Long id, String skuNo, int stock, int locked, String costPrice, Long spuId) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setSkuNo(skuNo);
        sku.setName(skuNo + " 规格");
        sku.setSpuId(spuId);
        sku.setStock(stock);
        sku.setLockedStock(locked);
        sku.setCostPrice(costPrice == null ? null : new BigDecimal(costPrice));
        sku.setStatus(1);
        return sku;
    }

    private static Spu spu(Long id, String name) {
        Spu spu = new Spu();
        spu.setId(id);
        spu.setName(name);
        return spu;
    }

    private static String monthKey(int offsetFromThisMonth) {
        return LocalDate.now().withDayOfMonth(1).plusMonths(offsetFromThisMonth)
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM"));
    }
}
