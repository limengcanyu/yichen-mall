package com.yichen.mall.product.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.StocktakeGapRows;
import com.yichen.mall.product.dto.StocktakeGapViews;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Stocktake;
import com.yichen.mall.product.entity.StocktakeItem;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.StockLogMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 盘点点差解释（M65）：区间推导、分桶排序、恒等式三态、锁定单列、截断与 limit 归一。
 *
 * <p>被依赖的 {@code StocktakeService.require / itemsOf} 是包内可见的真实方法，
 * 这里直接 mock 掉——它们的取数与报错文案由 {@code StocktakeServiceTest} 覆盖。
 */
class StocktakeGapServiceTest {

    private StocktakeService stocktakeService;
    private StockLogMapper stockLogMapper;
    private SkuMapper skuMapper;
    private StocktakeGapService service;

    private final LocalDateTime startedAt = LocalDateTime.of(2026, 12, 1, 9, 0);

    @BeforeEach
    void setUp() {
        stocktakeService = mock(StocktakeService.class);
        stockLogMapper = mock(StockLogMapper.class);
        skuMapper = mock(SkuMapper.class);
        service = new StocktakeGapService(stocktakeService, stockLogMapper, skuMapper);
        when(stockLogMapper.gapBuckets(any(), any(), any())).thenReturn(List.of());
        when(skuMapper.selectBatchIds(any())).thenReturn(List.of());
    }

    // ---------- 整单点差 ----------

    @Test
    void gapsBalancesWhenLogsExplainGap() {
        given(1L, List.of(item(11L, 1000L, 50, 50)), sku(1000L, 45));
        when(stockLogMapper.gapBuckets(any(), any(), any()))
                .thenReturn(List.of(bucket(1000L, 2, 3L, -5L, 0L)));

        StocktakeGapViews.GapView view = service.gaps(1L);

        StocktakeGapViews.GapRow row = view.rows().get(0);
        assertEquals(-5L, row.sumChange());
        assertEquals(45, row.currentStock());
        assertEquals(0L, row.unexplainedQty());
        assertEquals(0, row.diffQty());
        assertEquals(1, row.buckets().size());
        assertEquals("支付扣减", row.buckets().get(0).label());
    }

    @Test
    void gapsExposesUnexplainedWhenLogsMissing() {
        given(1L, List.of(item(11L, 1000L, 50, null)), sku(1000L, 45));

        StocktakeGapViews.GapRow row = service.gaps(1L).rows().get(0);

        assertEquals(0L, row.sumChange());
        assertEquals(-5L, row.unexplainedQty());
        assertTrue(row.buckets().isEmpty());
        assertNull(row.countedQty());
        assertNull(row.diffQty());
    }

    @Test
    void gapsKeepsLockedOutOfEquation() {
        given(1L, List.of(item(11L, 1000L, 50, null)), sku(1000L, 47));
        when(stockLogMapper.gapBuckets(any(), any(), any()))
                .thenReturn(List.of(bucket(1000L, 1, 1L, -3L, 3L)));

        StocktakeGapViews.GapRow row = service.gaps(1L).rows().get(0);

        assertEquals(-3L, row.sumChange());
        assertEquals(3L, row.sumLocked());
        // 47 = 50 − 3 + 0：锁定 3 件不参与，若参与则差额会被算成 −3
        assertEquals(0L, row.unexplainedQty());
    }

    @Test
    void gapsSortsBucketsWorstFirst() {
        given(1L, List.of(item(11L, 1000L, 10, null)), sku(1000L, 10));
        when(stockLogMapper.gapBuckets(any(), any(), any())).thenReturn(List.of(
                bucket(1000L, 8, 1L, 5L, 0L),
                bucket(1000L, 2, 2L, -8L, 0L),
                bucket(1000L, 9, 1L, -2L, 0L)));

        List<StocktakeGapViews.GapBucket> buckets = service.gaps(1L).rows().get(0).buckets();

        assertEquals(List.of(2, 9, 8), buckets.stream().map(StocktakeGapViews.GapBucket::type).toList());
        assertEquals(-5L, buckets.get(0).qty() + buckets.get(1).qty() + buckets.get(2).qty());
    }

    @Test
    void gapsLabelsFromStockLogType() {
        given(1L, List.of(item(11L, 1000L, 10, null)), sku(1000L, 10));
        when(stockLogMapper.gapBuckets(any(), any(), any()))
                .thenReturn(List.of(bucket(1000L, 99, 1L, 1L, 0L)));

        assertEquals("类型99", service.gaps(1L).rows().get(0).buckets().get(0).label());
    }

    @Test
    void gapsNullCurrentStockGivesNullUnexplained() {
        given(1L, List.of(item(11L, 1000L, 50, 48)), sku(1000L, 40));
        when(skuMapper.selectBatchIds(any())).thenReturn(List.of());

        StocktakeGapViews.GapRow row = service.gaps(1L).rows().get(0);

        assertNull(row.currentStock());
        assertNull(row.unexplainedQty());
        assertEquals(-2, row.diffQty());
    }

    @Test
    void gapsUsesCreatedAtWhenStartedAtNull() {
        Stocktake entity = stocktake(1L);
        entity.setStartedAt(null);
        entity.setCreatedAt(startedAt);
        when(stocktakeService.require(1L)).thenReturn(entity);
        when(stocktakeService.itemsOf(1L)).thenReturn(List.of());

        assertEquals(startedAt, service.gaps(1L).startedAt());
        verify(stockLogMapper, never()).gapBuckets(any(), any(), any());
    }

    @Test
    void gapsTruncatesAboveMaxRows() {
        List<StocktakeItem> items = new ArrayList<>();
        for (int i = 0; i < StocktakeGapService.MAX_ROWS + 1; i++) {
            items.add(item((long) (i + 1), 1000L + i, 5, null));
        }
        given(1L, items, sku(1000L, 5));

        StocktakeGapViews.GapView view = service.gaps(1L);

        assertTrue(view.truncated());
        assertEquals(StocktakeGapService.MAX_ROWS, view.rows().size());
    }

    @Test
    void gapsRejectsMissingStocktake() {
        when(stocktakeService.require(9L)).thenThrow(new BizException("盘点单不存在：9"));

        BizException ex = assertThrows(BizException.class, () -> service.gaps(9L));

        assertTrue(ex.getMessage().contains("盘点单不存在"));
    }

    @Test
    void gapsHandlesEmptyItems() {
        when(stocktakeService.require(1L)).thenReturn(stocktake(1L));
        when(stocktakeService.itemsOf(1L)).thenReturn(List.of());

        StocktakeGapViews.GapView view = service.gaps(1L);

        assertTrue(view.rows().isEmpty());
        assertEquals(false, view.truncated());
        verify(stockLogMapper, never()).gapBuckets(any(), any(), any());
    }

    // ---------- 单行流水 ----------

    @Test
    void logsReturnsChronologicalAscending() {
        given(1L, List.of(item(11L, 1000L, 5, null)), sku(1000L, 5));
        when(stockLogMapper.gapLogs(eq(1000L), any(), any(), anyInt())).thenReturn(List.of(
                log(3L, 9, -2, startedAt.plusHours(3)),
                log(2L, 2, -1, startedAt.plusHours(2)),
                log(1L, 1, -1, startedAt.plusHours(1))));

        StocktakeGapViews.LogView view = service.logs(1L, 11L, 20);

        assertEquals(List.of(1L, 2L, 3L), view.rows().stream().map(StocktakeGapViews.LogRow::id).toList());
        assertEquals("下单锁定", view.rows().get(0).changeTypeLabel());
        assertEquals(false, view.truncated());
    }

    @Test
    void logsMarksTruncatedWhenMoreRemain() {
        given(1L, List.of(item(11L, 1000L, 5, null)), sku(1000L, 5));
        List<StocktakeGapRows.GapLogRow> raw = new ArrayList<>();
        for (int i = 21; i >= 1; i--) {
            raw.add(log((long) i, 2, -1, startedAt.plusMinutes(i)));
        }
        when(stockLogMapper.gapLogs(eq(1000L), any(), any(), eq(21))).thenReturn(raw);

        StocktakeGapViews.LogView view = service.logs(1L, 11L, 20);

        assertTrue(view.truncated());
        assertEquals(20, view.rows().size());
        assertEquals(2L, view.rows().get(0).id());
    }

    @Test
    void logsNormalizesLimitToAllowedValues() {
        given(1L, List.of(item(11L, 1000L, 5, null)), sku(1000L, 5));
        when(stockLogMapper.gapLogs(eq(1000L), any(), any(), anyInt())).thenReturn(List.of());

        service.logs(1L, 11L, 37);

        verify(stockLogMapper).gapLogs(eq(1000L), any(), any(), eq(StocktakeGapService.DEFAULT_LIMIT + 1));
    }

    @Test
    void normalizeLimitFallsBackToDefault() {
        assertEquals(100, StocktakeGapService.normalizeLimit(null));
        assertEquals(100, StocktakeGapService.normalizeLimit(-5));
        assertEquals(200, StocktakeGapService.normalizeLimit(200));
        assertEquals(20, StocktakeGapService.normalizeLimit(20));
        assertEquals(100, StocktakeGapService.normalizeLimit(201));
    }

    @Test
    void logsRejectsItemNotInStocktake() {
        given(1L, List.of(item(11L, 1000L, 5, null)), sku(1000L, 5));

        BizException ex = assertThrows(BizException.class, () -> service.logs(1L, 12L, 20));

        assertTrue(ex.getMessage().contains("盘点明细不存在：12"));
    }

    @Test
    void logsRejectsMissingStocktake() {
        when(stocktakeService.require(9L)).thenThrow(new BizException("盘点单不存在：9"));

        BizException ex = assertThrows(BizException.class, () -> service.logs(9L, 11L, 20));

        assertTrue(ex.getMessage().contains("盘点单不存在"));
    }

    // ---------- 造数 ----------

    private void given(Long id, List<StocktakeItem> items, Sku sku) {
        when(stocktakeService.require(id)).thenReturn(stocktake(id));
        when(stocktakeService.itemsOf(id)).thenReturn(items);
        when(skuMapper.selectBatchIds(any())).thenReturn(List.of(sku));
    }

    private Stocktake stocktake(Long id) {
        Stocktake entity = new Stocktake();
        entity.setId(id);
        entity.setStocktakeNo("PC20261201000001");
        entity.setName("12 月全量盘点");
        entity.setStatus(Stocktake.STATUS_FINISHED);
        entity.setStartedAt(startedAt);
        entity.setCreatedAt(startedAt);
        return entity;
    }

    private static StocktakeItem item(Long itemId, Long skuId, int book, Integer counted) {
        StocktakeItem item = new StocktakeItem();
        item.setId(itemId);
        item.setSkuId(skuId);
        item.setSkuNo("SP000100-" + skuId);
        item.setSkuName("9 号电池");
        item.setSpuName("星辰电池");
        item.setBookQty(book);
        item.setCountedQty(counted);
        return item;
    }

    private static Sku sku(Long id, int stock) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setStock(stock);
        return sku;
    }

    private static StocktakeGapRows.GapTypeBucket bucket(Long skuId, int type, Long lines, Long qty,
                                                         Long locked) {
        return new StocktakeGapRows.GapTypeBucket(skuId, type, lines, qty, locked);
    }

    private static StocktakeGapRows.GapLogRow log(Long id, int type, int changeQty,
                                                  LocalDateTime at) {
        return new StocktakeGapRows.GapLogRow(id, type, changeQty, 0, null, null, null, "system",
                null, at);
    }
}
