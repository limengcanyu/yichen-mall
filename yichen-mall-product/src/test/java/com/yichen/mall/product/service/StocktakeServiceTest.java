package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.StocktakeCounts;
import com.yichen.mall.product.dto.StocktakeMonthDiff;
import com.yichen.mall.product.dto.StocktakeReasonRows;
import com.yichen.mall.product.dto.StocktakeRequests;
import com.yichen.mall.product.dto.StocktakeViews;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.entity.Stocktake;
import com.yichen.mall.product.entity.StocktakeItem;
import com.yichen.mall.product.entity.StocktakeReason;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.product.mapper.StocktakeItemMapper;
import com.yichen.mall.product.mapper.StocktakeMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 库存盘点单（M62）：范围生成与账面快照、填实盘、提交缺盘拒绝、按差异调整、盘亏不足整单拒绝、
 * 状态幂等、导出未盘留空。
 */
class StocktakeServiceTest {

    private StocktakeMapper stocktakeMapper;
    private StocktakeItemMapper itemMapper;
    private SkuMapper skuMapper;
    private SpuMapper spuMapper;
    private CategoryService categoryService;
    private SkuStockService skuStockService;
    private StocktakeReasonService stocktakeReasonService;
    private StocktakeService service;

    /**
     * 纯单测没有 MyBatis 启动流程，{@code LambdaQueryWrapper} 的方法引用需要先注册表元信息，
     * 否则报 {@code can not find lambda cache for this entity}。
     */
    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant =
                new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Stocktake.class);
        TableInfoHelper.initTableInfo(assistant, StocktakeItem.class);
        TableInfoHelper.initTableInfo(assistant, Sku.class);
        TableInfoHelper.initTableInfo(assistant, Spu.class);
    }

    @BeforeEach
    void setUp() {
        stocktakeMapper = mock(StocktakeMapper.class);
        itemMapper = mock(StocktakeItemMapper.class);
        skuMapper = mock(SkuMapper.class);
        spuMapper = mock(SpuMapper.class);
        categoryService = mock(CategoryService.class);
        skuStockService = mock(SkuStockService.class);
        stocktakeReasonService = mock(StocktakeReasonService.class);
        service = new StocktakeService(stocktakeMapper, itemMapper, skuMapper, spuMapper,
                categoryService, skuStockService, stocktakeReasonService, new CsvCodec());
        when(skuMapper.selectBatchIds(any())).thenReturn(List.of());
        when(spuMapper.selectBatchIds(any())).thenReturn(List.of());
        when(itemMapper.selectList(any())).thenReturn(List.of());
        when(itemMapper.selectCount(any())).thenReturn(0L);
        when(itemMapper.summarize(any())).thenReturn(List.of());
        when(stocktakeMapper.selectCount(any())).thenReturn(0L);
        when(stocktakeMapper.update(any(), any())).thenReturn(1);
        doAnswer(invocation -> {
            ((Stocktake) invocation.getArgument(0)).setId(1L);
            return 1;
        }).when(stocktakeMapper).insert(any(Stocktake.class));
    }

    // ---------- 建单 ----------

    @Test
    void createAllScopeSnapshotsBookQty() {
        when(skuMapper.selectList(any())).thenReturn(List.of(sku(11L, 40), sku(12L, 8)));
        when(spuMapper.selectBatchIds(any())).thenReturn(List.of(spu(21L, "星辰 X5 Pro")));

        StocktakeViews.CreateResult result = service.create(request(1, null, null), "admin");

        assertEquals(2, result.itemCount());
        assertEquals(Stocktake.STATUS_COUNTING, result.status());
        assertTrue(result.stocktakeNo().startsWith("PC"));
        ArgumentCaptor<StocktakeItem> captor = ArgumentCaptor.forClass(StocktakeItem.class);
        verify(itemMapper, times(2)).insert(captor.capture());
        assertEquals(40, captor.getAllValues().get(0).getBookQty());
        assertEquals(8, captor.getAllValues().get(1).getBookQty());
        assertEquals("星辰 X5 Pro", captor.getAllValues().get(0).getSpuName());
        assertNull(captor.getAllValues().get(0).getCountedQty());
    }

    @Test
    void createRejectsShortName() {
        BizException ex = assertThrows(BizException.class,
                () -> service.create(new StocktakeRequests.Create("盘", 1, null, null, null), "admin"));

        assertTrue(ex.getMessage().contains("盘点名称必填，2~64 字"));
        verify(stocktakeMapper, never()).insert(any(Stocktake.class));
    }

    @Test
    void createRejectsBlankName() {
        BizException ex = assertThrows(BizException.class,
                () -> service.create(new StocktakeRequests.Create("   ", 1, null, null, null), "admin"));

        assertTrue(ex.getMessage().contains("盘点名称必填"));
    }

    @Test
    void createRejectsEmptyScope() {
        when(skuMapper.selectList(any())).thenReturn(List.of());

        BizException ex = assertThrows(BizException.class,
                () -> service.create(request(1, null, null), "admin"));

        assertTrue(ex.getMessage().contains("没有可盘点的 SKU"));
    }

    @Test
    void createRejectsTooManyItems() {
        List<Sku> many = new ArrayList<>();
        for (long i = 1; i <= StocktakeService.MAX_ITEMS + 1; i++) {
            many.add(sku(i, 1));
        }
        when(skuMapper.selectList(any())).thenReturn(many);

        BizException ex = assertThrows(BizException.class,
                () -> service.create(request(1, null, null), "admin"));

        assertTrue(ex.getMessage().contains("盘点范围过大（2001 行）"));
        verify(itemMapper, never()).insert(any(StocktakeItem.class));
    }

    @Test
    void createCategoryScopeUsesSubtree() {
        when(categoryService.subtreeIds(3L)).thenReturn(List.of(3L, 9L));
        when(spuMapper.selectList(any())).thenReturn(List.of(spu(21L, "手机")));
        when(skuMapper.selectList(any())).thenReturn(List.of(sku(11L, 5)));

        StocktakeViews.CreateResult result = service.create(request(2, 3L, null), "admin");

        assertEquals(1, result.itemCount());
        ArgumentCaptor<Stocktake> captor = ArgumentCaptor.forClass(Stocktake.class);
        verify(stocktakeMapper).insert(captor.capture());
        assertEquals("分类 #3（2 个分类）", captor.getValue().getScopeRef());
    }

    @Test
    void createCategoryWithoutSpuReportsEmpty() {
        when(categoryService.subtreeIds(3L)).thenReturn(List.of(3L));
        when(spuMapper.selectList(any())).thenReturn(List.of());

        BizException ex = assertThrows(BizException.class,
                () -> service.create(request(2, 3L, null), "admin"));

        assertTrue(ex.getMessage().contains("没有可盘点的 SKU"));
    }

    @Test
    void createSkuScopeKeepsPickedOrderAndAllowsDisabled() {
        when(skuMapper.selectBatchIds(any())).thenReturn(List.of(sku(11L, 4), sku(12L, 6)));

        service.create(request(3, null, List.of(12L, 11L)), "admin");

        ArgumentCaptor<StocktakeItem> captor = ArgumentCaptor.forClass(StocktakeItem.class);
        verify(itemMapper, times(2)).insert(captor.capture());
        assertEquals(12L, captor.getAllValues().get(0).getSkuId());
        assertEquals(11L, captor.getAllValues().get(1).getSkuId());
    }

    @Test
    void createSkuScopeRejectsUnknownSku() {
        when(skuMapper.selectBatchIds(any())).thenReturn(List.of());

        BizException ex = assertThrows(BizException.class,
                () -> service.create(request(3, null, List.of(11L)), "admin"));

        assertTrue(ex.getMessage().contains("SKU 不存在：11"));
    }

    @Test
    void createSkuScopeRejectsEmptyPick() {
        BizException ex = assertThrows(BizException.class,
                () -> service.create(request(3, null, List.of()), "admin"));

        assertTrue(ex.getMessage().contains("请选择至少一个 SKU"));
    }

    @Test
    void createSkuScopeRejectsTooManyPicks() {
        List<Long> picks = new ArrayList<>();
        for (long i = 1; i <= StocktakeService.MAX_SKU_PICK + 1; i++) {
            picks.add(i);
        }

        BizException ex = assertThrows(BizException.class,
                () -> service.create(request(3, null, picks), "admin"));

        assertTrue(ex.getMessage().contains("一次最多选择 500 个 SKU"));
    }

    // ---------- 填实盘 ----------

    @Test
    void saveCountsUpdatesOnlyGivenRows() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_COUNTING));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(101L, 10, null), item(102L, 5, null)));
        when(itemMapper.selectCount(any())).thenReturn(1L);

        service.saveCounts(1L, batch(countItem(101L, 8)), "admin");

        verify(itemMapper, times(1)).update(isNull(), any());
        verify(stocktakeMapper).update(isNull(), any());
    }

    @Test
    void saveCountsRejectsNonCountingStatus() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_PENDING));

        BizException ex = assertThrows(BizException.class,
                () -> service.saveCounts(1L, batch(countItem(101L, 8)), "admin"));

        assertTrue(ex.getMessage().contains("只有盘点中的单据可以修改实盘"));
        verify(itemMapper, never()).update(any(), any());
    }

    @Test
    void saveCountsRejectsUnknownItem() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_COUNTING));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(101L, 10, null)));

        BizException ex = assertThrows(BizException.class,
                () -> service.saveCounts(1L, batch(countItem(999L, 8)), "admin"));

        assertTrue(ex.getMessage().contains("盘点明细不存在：999"));
    }

    @Test
    void saveCountsRejectsDuplicateItem() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_COUNTING));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(101L, 10, null)));

        BizException ex = assertThrows(BizException.class,
                () -> service.saveCounts(1L, batch(countItem(101L, 8), countItem(101L, 9)), "admin"));

        assertTrue(ex.getMessage().contains("同一明细行只能填一次：101"));
    }

    // ---------- 提交 ----------

    @Test
    void submitRejectsMissingCounts() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_COUNTING));
        when(itemMapper.selectCount(any())).thenReturn(3L);

        BizException ex = assertThrows(BizException.class, () -> service.submit(1L, "admin"));

        assertTrue(ex.getMessage().contains("还有 3 行没有实盘"));
        verify(stocktakeMapper, never()).update(any(), any());
    }

    @Test
    void submitMovesCountingToPending() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_COUNTING));
        when(itemMapper.selectCount(any())).thenReturn(0L);

        StocktakeViews.Detail detail = service.submit(1L, "admin");

        verify(stocktakeMapper).update(isNull(), any());
    }

    @Test
    void submitIsIdempotentWhenPending() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_PENDING));

        service.submit(1L, "admin");

        verify(stocktakeMapper, never()).update(any(), any());
    }

    // ---------- 确认 ----------

    @Test
    void confirmAdjustsByDiffAndSkipsZeroDiff() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_PENDING));
        when(itemMapper.selectList(any())).thenReturn(List.of(
                item(101L, 10, 8), item(102L, 5, 5), item(103L, 3, 7)));
        when(skuMapper.selectBatchIds(any())).thenReturn(List.of(
                sku(11L, 20), sku(12L, 5), sku(13L, 3)));

        service.confirm(1L, "admin");

        verify(skuStockService).countAdjust(11L, -2, "PC20261226000001", "admin", "盘点差异");
        verify(skuStockService).countAdjust(13L, 4, "PC20261226000001", "admin", "盘点差异");
        verify(skuStockService, never()).countAdjust(eq(12L), anyInt(), any(), any(), any());
    }

    @Test
    void confirmRejectsWhenLossExceedsStock() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_PENDING));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(101L, 10, 0)));
        when(skuMapper.selectBatchIds(any())).thenReturn(List.of(sku(11L, 3)));

        BizException ex = assertThrows(BizException.class, () -> service.confirm(1L, "admin"));

        assertTrue(ex.getMessage().contains("盘亏后可用库存不足"));
        assertTrue(ex.getMessage().contains("当前 3 件，盘亏 10 件"));
        verify(skuStockService, never()).countAdjust(anyLong(), anyInt(), any(), any(), any());
    }

    @Test
    void confirmRejectsNonPendingStatus() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_COUNTING));
        when(stocktakeMapper.update(any(), any())).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> service.confirm(1L, "admin"));

        assertTrue(ex.getMessage().contains("只有待审核的单据可以确认"));
        verify(skuStockService, never()).countAdjust(anyLong(), anyInt(), any(), any(), any());
    }

    @Test
    void confirmIsIdempotentWhenFinished() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_FINISHED));

        service.confirm(1L, "admin");

        verify(stocktakeMapper, never()).update(any(), any());
    }

    // ---------- 取消 ----------

    @Test
    void cancelMovesCountingToCanceled() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_COUNTING));

        service.cancel(1L, "admin");

        verify(stocktakeMapper).update(isNull(), any());
    }

    @Test
    void cancelRejectsFinished() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_FINISHED));
        when(stocktakeMapper.update(any(), any())).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> service.cancel(1L, "admin"));

        assertTrue(ex.getMessage().contains("只有盘点中或待审核的单据可以取消"));
    }

    // ---------- 查询与导出 ----------

    @Test
    void pageFillsCountsFromItems() {
        Page<Stocktake> page = new Page<>(1, 10);
        page.setRecords(List.of(stocktake(1L, Stocktake.STATUS_COUNTING)));
        page.setTotal(1);
        when(stocktakeMapper.selectPage(any(), any())).thenReturn(page);
        when(itemMapper.summarize(any())).thenReturn(List.of(new StocktakeCounts(1L, 25, 3, 12, 5)));

        PageResult<StocktakeViews.ListRow> result = service.page(null, null, 1, 10);

        assertEquals(1, result.getTotal());
        assertEquals(25, result.getRecords().get(0).countedCount());
        assertEquals(3, result.getRecords().get(0).diffCount());
        assertEquals(12, result.getRecords().get(0).gainQty());
        assertEquals(5, result.getRecords().get(0).lossQty());
    }

    @Test
    void pageRejectsLongKeyword() {
        BizException ex = assertThrows(BizException.class,
                () -> service.page(null, "x".repeat(33), 1, 10));

        assertTrue(ex.getMessage().contains("关键词最多 32 字"));
    }

    @Test
    void summaryReportsCountsAndMonthDiff() {
        when(stocktakeMapper.selectCount(any())).thenReturn(2L);
        when(itemMapper.monthDiff(any())).thenReturn(new StocktakeMonthDiff(12L, 5L));

        StocktakeViews.Summary summary = service.summary();

        assertEquals(2, summary.counting());
        assertEquals(2, summary.pending());
        assertEquals(2, summary.finishedThisMonth());
        assertEquals(12, summary.monthGainQty());
        assertEquals(5, summary.monthLossQty());
    }

    @Test
    void detailComputesDiffAndCurrentStock() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_COUNTING));
        when(itemMapper.selectList(any())).thenReturn(List.of(
                item(101L, 10, 7), item(102L, 4, null)));
        when(skuMapper.selectBatchIds(any())).thenReturn(List.of(sku(11L, 9), sku(12L, 4)));

        StocktakeViews.Detail detail = service.detail(1L);

        assertEquals(1, detail.countedCount());
        assertEquals(1, detail.diffCount());
        assertEquals(0, detail.gainQty());
        assertEquals(3, detail.lossQty());
        assertEquals(-3, detail.items().get(0).diffQty());
        assertEquals(9, detail.items().get(0).currentStock());
        assertNull(detail.items().get(1).diffQty());
    }

    @Test
    void exportCsvLeavesUncountedCellsBlank() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_COUNTING));
        when(itemMapper.selectList(any())).thenReturn(List.of(
                item(101L, 10, 7), item(102L, 4, null)));

        String csv = new String(service.exportCsv(1L), StandardCharsets.UTF_8);

        assertTrue(csv.startsWith(CsvCodec.BOM));
        assertTrue(csv.contains("stocktakeNo,skuNo,skuName,spuName,bookQty,countedQty,diffQty"));
        assertTrue(csv.contains("PC20261226000001,SKU-11,商品 11,商品 11,10,7,-3"));
        assertTrue(csv.contains("PC20261226000001,SKU-12,商品 12,商品 12,4,,"));
    }

    @Test
    void missingStocktakeIsNotFound() {
        when(stocktakeMapper.selectById(9L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.detail(9L));

        assertTrue(ex.getMessage().contains("盘点单不存在：9"));
    }

    // ---------- 归因（M64） ----------

    @Test
    void saveReasonsWritesOnlyReasonCodeOnFinishedOrder() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_FINISHED));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(101L, 10, 7)));
        when(stocktakeReasonService.resolveForAssign("LOST", -3)).thenReturn("LOST");

        service.saveReasons(1L, reasonBatch(itemReason(101L, "lost")));

        ArgumentCaptor<Wrapper<StocktakeItem>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(itemMapper).update(isNull(), captor.capture());
        String set = ((LambdaUpdateWrapper<StocktakeItem>) captor.getValue()).getSqlSet();
        assertTrue(set.contains("reason_code"));
        assertTrue(!set.contains("counted_qty") && !set.contains("book_qty"));
        verify(skuStockService, never()).countAdjust(anyLong(), anyInt(), any(), any(), any());
    }

    @Test
    void saveReasonsRejectsCanceledOrder() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_CANCELED));

        BizException ex = assertThrows(BizException.class,
                () -> service.saveReasons(1L, reasonBatch(itemReason(101L, "LOST"))));

        assertTrue(ex.getMessage().contains("已取消的盘点单不能归因"));
        verify(itemMapper, never()).update(any(), any());
    }

    @Test
    void saveReasonsRejectsUncountedRow() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_FINISHED));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(101L, 10, null)));

        BizException ex = assertThrows(BizException.class,
                () -> service.saveReasons(1L, reasonBatch(itemReason(101L, "LOST"))));

        assertTrue(ex.getMessage().contains("「SKU-11」还没盘，无法归因"));
    }

    @Test
    void saveReasonsRejectsZeroDiffRow() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_FINISHED));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(101L, 10, 10)));

        BizException ex = assertThrows(BizException.class,
                () -> service.saveReasons(1L, reasonBatch(itemReason(101L, "LOST"))));

        assertTrue(ex.getMessage().contains("没有差异，无需归因"));
        verify(stocktakeReasonService, never()).resolveForAssign(any(), anyInt());
    }

    @Test
    void saveReasonsAllowsClearingCode() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_FINISHED));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(101L, 10, 7)));

        service.saveReasons(1L, reasonBatch(itemReason(101L, "  ")));

        verify(stocktakeReasonService, never()).resolveForAssign(any(), anyInt());
        verify(itemMapper, times(1)).update(isNull(), any());
    }

    @Test
    void saveReasonsRejectsDuplicateRow() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_FINISHED));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(101L, 10, 7)));

        BizException ex = assertThrows(BizException.class,
                () -> service.saveReasons(1L, reasonBatch(
                        itemReason(101L, "LOST"), itemReason(101L, "OTHER"))));

        assertTrue(ex.getMessage().contains("同一明细行只能归因一次：101"));
    }

    @Test
    void saveReasonsRejectsUnknownRow() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_FINISHED));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(101L, 10, 7)));

        BizException ex = assertThrows(BizException.class,
                () -> service.saveReasons(1L, reasonBatch(itemReason(999L, "LOST"))));

        assertTrue(ex.getMessage().contains("盘点明细不存在：999"));
    }

    @Test
    void saveReasonsRejectsMissingItemId() {
        when(stocktakeMapper.selectById(1L)).thenReturn(stocktake(1L, Stocktake.STATUS_FINISHED));

        BizException ex = assertThrows(BizException.class,
                () -> service.saveReasons(1L, reasonBatch(new StocktakeRequests.ItemReason(null, "LOST"))));

        assertTrue(ex.getMessage().contains("请选择要归因的明细行"));
    }

    @Test
    void reasonSummaryGroupsByReasonAndKeepsUnclassifiedLast() {
        when(stocktakeReasonService.listAll()).thenReturn(List.of(reason("LOST", "丢失/短少")));
        when(itemMapper.reasonBuckets(any(), any(), any())).thenReturn(List.of(
                new StocktakeReasonRows.ReasonBucket("PICK_ERROR", 1L, 3L),
                new StocktakeReasonRows.ReasonBucket("LOST", 2L, 8L),
                new StocktakeReasonRows.ReasonBucket("", 1L, 2L)));

        StocktakeViews.ReasonSummaryView view = service.reasonSummary(6, "loss");

        assertEquals(6, view.months());
        assertEquals("loss", view.direction());
        assertEquals(4, view.totalLines());
        assertEquals(13, view.totalQty());
        assertEquals(2, view.rows().size());
        assertEquals("LOST", view.rows().get(0).reasonCode());
        assertEquals("丢失/短少", view.rows().get(0).reasonName());
        assertEquals(8, view.rows().get(0).qty());
        assertEquals("PICK_ERROR", view.rows().get(1).reasonCode());
        assertEquals("PICK_ERROR", view.rows().get(1).reasonName());
        assertEquals(1, view.unclassified().lines());
        assertEquals(2, view.unclassified().qty());
    }

    @Test
    void reasonSummaryNormalizesMonthsAndDirection() {
        when(stocktakeReasonService.listAll()).thenReturn(List.of());
        when(itemMapper.reasonBuckets(any(), any(), any())).thenReturn(List.of());

        StocktakeViews.ReasonSummaryView view = service.reasonSummary(5, "GAIN");

        assertEquals(6, view.months());
        assertEquals("gain", view.direction());
        assertTrue(view.rows().isEmpty());
        assertEquals(0, view.unclassified().lines());
    }

    // ---------- 造数 ----------

    private StocktakeRequests.Create request(int scope, Long categoryId, List<Long> skuIds) {
        return new StocktakeRequests.Create("12 月全仓盘点", scope, categoryId, skuIds, null);
    }

    private StocktakeRequests.CountBatch batch(StocktakeRequests.CountItem... items) {
        return new StocktakeRequests.CountBatch(List.of(items));
    }

    private StocktakeRequests.ReasonBatch reasonBatch(StocktakeRequests.ItemReason... items) {
        return new StocktakeRequests.ReasonBatch(List.of(items));
    }

    private StocktakeRequests.ItemReason itemReason(Long itemId, String reasonCode) {
        return new StocktakeRequests.ItemReason(itemId, reasonCode);
    }

    private StocktakeReason reason(String code, String name) {
        StocktakeReason reason = new StocktakeReason();
        reason.setCode(code);
        reason.setName(name);
        return reason;
    }

    private StocktakeRequests.CountItem countItem(Long itemId, int countedQty) {
        return new StocktakeRequests.CountItem(itemId, countedQty, null);
    }

    private Stocktake stocktake(Long id, int status) {
        Stocktake entity = new Stocktake();
        entity.setId(id);
        entity.setStocktakeNo("PC20261226000001");
        entity.setName("12 月全仓盘点");
        entity.setScope(Stocktake.SCOPE_ALL);
        entity.setStatus(status);
        entity.setItemCount(2);
        return entity;
    }

    private StocktakeItem item(Long id, int bookQty, Integer countedQty) {
        StocktakeItem item = new StocktakeItem();
        item.setId(id);
        item.setStocktakeId(1L);
        item.setSkuId(id - 90);
        item.setSkuNo("SKU-" + (id - 90));
        item.setSkuName("商品 " + (id - 90));
        item.setSpuName("商品 " + (id - 90));
        item.setBookQty(bookQty);
        item.setCountedQty(countedQty);
        return item;
    }

    private Sku sku(Long id, int stock) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setSpuId(21L);
        sku.setSkuNo("SKU-" + id);
        sku.setName("商品 " + id);
        sku.setStock(stock);
        sku.setLockedStock(0);
        sku.setStatus(1);
        return sku;
    }

    private Spu spu(Long id, String name) {
        Spu spu = new Spu();
        spu.setId(id);
        spu.setName(name);
        return spu;
    }
}
