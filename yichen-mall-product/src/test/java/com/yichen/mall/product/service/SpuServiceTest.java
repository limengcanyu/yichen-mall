package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.product.dto.SpuCreateRequest;
import com.yichen.mall.product.dto.SpuUpdateRequest;
import com.yichen.mall.product.entity.Category;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.CategoryMapper;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 商品域纯逻辑单测：创建落库、列表下限价、上下架校验、分类子级展开。
 */
class SpuServiceTest {

    private SpuMapper spuMapper;
    private SkuMapper skuMapper;
    private CategoryMapper categoryMapper;
    private SkuReferenceChecker skuReferenceChecker;
    private FlashSaleService flashSaleService;
    private SpuNoService spuNoService;
    private CatalogCountCache catalogCountCache;
    private SpuImageService spuImageService;
    private SupplierService supplierService;
    /** 可控时钟：验证 TTL 过期不必真的等 30 秒。 */
    private final java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong(
            1_000_000L);
    private SpuService service;

    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Spu.class);
        TableInfoHelper.initTableInfo(assistant, Sku.class);
        TableInfoHelper.initTableInfo(assistant, Category.class);
    }

    @BeforeEach
    void setUp() {
        spuMapper = mock(SpuMapper.class);
        skuMapper = mock(SkuMapper.class);
        categoryMapper = mock(CategoryMapper.class);
        skuReferenceChecker = mock(SkuReferenceChecker.class);
        flashSaleService = mock(FlashSaleService.class);
        // 默认没有限时折扣命中：M31 之前的用例都按「SKU 原价即展示价」验证
        org.mockito.Mockito.when(flashSaleService.pricesOf(org.mockito.ArgumentMatchers.any()))
                .thenReturn(java.util.Map.of());
        // 编码回写默认成功（M44）：真实 SpuNoService 依赖两个 mapper，用真实实例避免再 mock 一层
        org.mockito.Mockito.when(spuMapper.fillSpuNo(any(), any())).thenReturn(1);
        org.mockito.Mockito.when(skuMapper.fillSkuNo(any(), any())).thenReturn(1);
        spuNoService = new SpuNoService(spuMapper, skuMapper,
                mock(com.yichen.mall.framework.tenant.TenantDirectory.class));
        // 列表计数默认返回 0（M48-1：total 不再由 selectPage 带出，改由 selectCount 单独取）
        org.mockito.Mockito.when(spuMapper.selectCount(any())).thenReturn(0L);
        catalogCountCache = newCatalogCountCache(30L);
        // 相册与详情图（M49）：默认空快照，详情用例不关心图片
        spuImageService = mock(SpuImageService.class);
        org.mockito.Mockito.when(spuImageService.imagesOf(any()))
                .thenReturn(SpuImageService.SpuImages.EMPTY);
        // 供应商（M57）：默认没有供应商，SKU 的 supplierId 走「未指定」
        supplierService = mock(SupplierService.class);
        org.mockito.Mockito.when(supplierService.byIds(any())).thenReturn(java.util.Map.of());
        service = new SpuService(spuMapper, skuMapper, categoryMapper, skuReferenceChecker,
                flashSaleService, spuNoService, catalogCountCache, spuImageService, supplierService);
    }

    @Test
    void createInsertsSpuAndAllSkus() {
        SpuCreateRequest request = new SpuCreateRequest();
        request.setName("新疆灰枣");
        request.setCategoryId(142L);
        request.setSubTitle("皮薄肉厚");
        request.setSkus(List.of(skuItem("500g", "39.00", 100), skuItem("1kg", "69.00", 50)));
        when(spuMapper.insert(any(Spu.class))).thenAnswer(inv -> {
            inv.getArgument(0, Spu.class).setId(200L);
            return 1;
        });
        when(skuMapper.insert(any(Sku.class))).thenAnswer(inv -> {
            Sku inserted = inv.getArgument(0, Sku.class);
            inserted.setId(inserted.getStock() == 100 ? 201L : 202L);
            return 1;
        });

        Long id = service.create(request);

        assertEquals(200L, id);
        ArgumentCaptor<Spu> spuCaptor = ArgumentCaptor.forClass(Spu.class);
        verify(spuMapper).insert(spuCaptor.capture());
        assertEquals("新疆灰枣", spuCaptor.getValue().getName());
        assertEquals(0, spuCaptor.getValue().getStatus());
        assertEquals(0L, spuCaptor.getValue().getTenantId());

        ArgumentCaptor<Sku> skuCaptor = ArgumentCaptor.forClass(Sku.class);
        verify(skuMapper, times(2)).insert(skuCaptor.capture());
        assertEquals(200L, skuCaptor.getAllValues().get(0).getSpuId());
        assertEquals("500g", skuCaptor.getAllValues().get(0).getName());
        assertEquals(1, skuCaptor.getAllValues().get(0).getStatus());
        assertEquals(0L, skuCaptor.getAllValues().get(1).getTenantId());
        // M44：编码按 id 先插后回写
        assertEquals("SP000200", spuCaptor.getValue().getSpuNo());
        assertEquals("SP000200-0201", skuCaptor.getAllValues().get(0).getSkuNo());
        assertEquals("SP000200-0202", skuCaptor.getAllValues().get(1).getSkuNo());
    }

    @Test
    void createStoresSkuSupplierAndTreatsZeroAsUnset() {
        SpuCreateRequest request = new SpuCreateRequest();
        request.setName("新疆灰枣");
        request.setCategoryId(142L);
        SpuCreateRequest.SkuItem withSupplier = skuItem("500g", "39.00", 100);
        withSupplier.setSupplierId(9L);
        SpuCreateRequest.SkuItem zeroPicksNoSupplier = skuItem("1kg", "69.00", 50);
        zeroPicksNoSupplier.setSupplierId(0L);
        request.setSkus(List.of(withSupplier, zeroPicksNoSupplier));
        when(spuMapper.insert(any(Spu.class))).thenAnswer(inv -> {
            inv.getArgument(0, Spu.class).setId(200L);
            return 1;
        });
        when(skuMapper.insert(any(Sku.class))).thenReturn(1);
        org.mockito.Mockito.when(supplierService.normalizeSkuSupplier(any()))
                .thenAnswer(inv -> inv.getArgument(0));

        service.create(request);

        ArgumentCaptor<Sku> skuCaptor = ArgumentCaptor.forClass(Sku.class);
        verify(skuMapper, times(2)).insert(skuCaptor.capture());
        assertEquals(9L, skuCaptor.getAllValues().get(0).getSupplierId());
        // 0 与 null 同义：不挂供应商，也不报错
        assertNull(skuCaptor.getAllValues().get(1).getSupplierId());
    }

    @Test
    void updateClearsSkuSupplierWithZero() {
        when(spuMapper.selectById(200L)).thenReturn(spu(200L, 1));
        Sku target = sku(1023L, 200L, "39.00");
        target.setSupplierId(9L);
        when(skuMapper.selectList(any())).thenReturn(List.of(target));
        SpuUpdateRequest request = new SpuUpdateRequest();
        request.setName("改个名");
        request.setCategoryId(142L);
        SpuUpdateRequest.SkuItem item = new SpuUpdateRequest.SkuItem();
        item.setId(1023L);
        item.setName("SKU-1023");
        item.setPrice(new BigDecimal("39.00"));
        item.setSupplierId(0L);
        request.setSkus(List.of(item));

        service.update(200L, request);

        // 清空必须走 set()：updateById 会跳过 null，直接改实体清不掉
        verify(skuMapper).update(org.mockito.ArgumentMatchers.isNull(), any());
    }

    @Test
    void createKeepsCustomNosAndSkipsGeneration() {
        SpuCreateRequest request = new SpuCreateRequest();
        request.setSpuNo(" spring-01 ");
        request.setName("手冲壶");
        request.setCategoryId(3L);
        SpuCreateRequest.SkuItem item = skuItem("标准款", "129.00", 10);
        item.setSkuNo("spring-01-a1");
        request.setSkus(List.of(item));
        when(spuMapper.insert(any(Spu.class))).thenAnswer(inv -> {
            inv.getArgument(0, Spu.class).setId(300L);
            return 1;
        });
        when(skuMapper.insert(any(Sku.class))).thenAnswer(inv -> {
            inv.getArgument(0, Sku.class).setId(301L);
            return 1;
        });

        service.create(request);

        verify(spuMapper, never()).fillSpuNo(any(), any());
        verify(skuMapper, never()).fillSkuNo(any(), any());
        ArgumentCaptor<Spu> spuCaptor = ArgumentCaptor.forClass(Spu.class);
        verify(spuMapper).insert(spuCaptor.capture());
        assertEquals("SPRING-01", spuCaptor.getValue().getSpuNo());
        ArgumentCaptor<Sku> skuCaptor = ArgumentCaptor.forClass(Sku.class);
        verify(skuMapper).insert(skuCaptor.capture());
        assertEquals("SPRING-01-A1", skuCaptor.getValue().getSkuNo());
    }

    @Test
    void createRejectsDuplicatedCustomSpuNo() {
        SpuCreateRequest request = new SpuCreateRequest();
        request.setSpuNo("SPRING-01");
        request.setName("手冲壶");
        request.setCategoryId(3L);
        request.setSkus(List.of(skuItem("标准款", "129.00", 10)));
        when(spuMapper.selectCount(any())).thenReturn(1L);

        BizException ex = assertThrows(BizException.class, () -> service.create(request));

        assertTrue(ex.getMessage().contains("商品编码已存在"));
        verify(spuMapper, never()).insert(any(Spu.class));
    }

    @Test
    void updateFillsSkuNoForNewSku() {
        when(spuMapper.selectById(1L)).thenReturn(spu(1L));
        when(skuMapper.selectList(any())).thenReturn(List.of());
        when(skuMapper.insert(any(Sku.class))).thenAnswer(inv -> {
            inv.getArgument(0, Sku.class).setId(55L);
            return 1;
        });

        service.update(1L, updateRequest(List.of(newItem("新增规格", "99.00", 30, 1))));

        ArgumentCaptor<Sku> inserted = ArgumentCaptor.forClass(Sku.class);
        verify(skuMapper).insert(inserted.capture());
        assertEquals("SP000001-0055", inserted.getValue().getSkuNo());
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageClampsAndMapsDefaults() {
        Page<Spu> page = new Page<>();
        Spu spu = spu(200L, 1);
        spu.setScore(null);
        spu.setCommentCount(null);
        page.setRecords(List.of(spu));
        page.setTotal(1);
        when(spuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        var result = service.page(-1, 100_000, 142L, "灰枣");

        assertEquals(1L, result.getTotal());
        Map<String, Object> row = result.getRecords().get(0);
        assertEquals(BigDecimal.ZERO, row.get("score"));
        assertEquals(0, row.get("commentCount"));
        assertEquals(0, row.get("soldCount"));
        ArgumentCaptor<Page<Spu>> pageCaptor = ArgumentCaptor.forClass(Page.class);
        verify(spuMapper).selectPage(pageCaptor.capture(), any());
        assertEquals(1L, pageCaptor.getValue().getCurrent());
        assertEquals(100L, pageCaptor.getValue().getSize());
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageExposesSoldCount() {
        Page<Spu> page = new Page<>();
        Spu spu = spu(200L, 1);
        spu.setSoldCount(37);
        page.setRecords(List.of(spu));
        page.setTotal(1);
        when(spuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        Map<String, Object> row = service.page(1, 10, null, null).getRecords().get(0);

        assertEquals(37, row.get("soldCount"));
    }

    @Test
    void detailMissingThrows() {
        when(spuMapper.selectById(200L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.detail(200L));
        assertEquals("商品不存在", ex.getMessage());
    }

    @Test
    void detailIncludesAllSkus() {
        when(spuMapper.selectById(200L)).thenReturn(spu(200L, 0));
        Sku sku = sku(1023L, 200L, "39.00");
        when(skuMapper.selectList(any())).thenReturn(List.of(sku));

        Map<String, Object> detail = service.detail(200L);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> skus = (List<Map<String, Object>>) detail.get("skus");
        assertEquals(1, skus.size());
        assertEquals("SKU-1023", skus.get(0).get("name"));
        assertEquals(0, detail.get("soldCount"), "soldCount 为空时按 0 输出");
    }

    @Test
    void createWritesAlbumAndDetailImages() {
        SpuCreateRequest request = new SpuCreateRequest();
        request.setName("岩烧吐司");
        request.setCategoryId(142L);
        request.setSkus(List.of(skuItem("6 片装", "19.90", 30)));
        request.setImages(List.of("/album-1.png", "/album-2.png"));
        request.setDetailImages(List.of("/detail-1.png"));
        when(spuMapper.insert(any(Spu.class))).thenAnswer(inv -> {
            inv.getArgument(0, Spu.class).setId(300L);
            return 1;
        });
        when(skuMapper.insert(any(Sku.class))).thenAnswer(inv -> {
            inv.getArgument(0, Sku.class).setId(301L);
            return 1;
        });

        service.create(request);

        verify(spuImageService).replace(300L, SpuImageService.TYPE_ALBUM,
                List.of("/album-1.png", "/album-2.png"));
        verify(spuImageService).replace(300L, SpuImageService.TYPE_DETAIL, List.of("/detail-1.png"));
    }

    @Test
    void updateWithoutImageFieldsLeavesImagesUntouched() {
        Spu existing = spu(200L, 1);
        when(spuMapper.selectById(200L)).thenReturn(existing);
        Sku sku = sku(1023L, 200L, "39.00");
        when(skuMapper.selectList(any())).thenReturn(List.of(sku));
        SpuUpdateRequest request = new SpuUpdateRequest();
        request.setName("改个名");
        request.setCategoryId(142L);
        SpuUpdateRequest.SkuItem item = new SpuUpdateRequest.SkuItem();
        item.setId(1023L);
        item.setName("SKU-1023");
        item.setPrice(new BigDecimal("39.00"));
        request.setSkus(List.of(item));

        service.update(200L, request);

        // 没带 images / detailImages 就传 null（replace 内部不动），不能把相册清空
        verify(spuImageService).replace(200L, SpuImageService.TYPE_ALBUM, null);
        verify(spuImageService).replace(200L, SpuImageService.TYPE_DETAIL, null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void detailIncludesAlbumAndDetailImages() {
        when(spuMapper.selectById(200L)).thenReturn(spu(200L, 0));
        when(skuMapper.selectList(any())).thenReturn(List.of());
        when(spuImageService.imagesOf(200L)).thenReturn(new SpuImageService.SpuImages(
                List.of("/a1.png", "/a2.png"), List.of("/d1.png")));

        Map<String, Object> detail = service.detail(200L);

        assertEquals(List.of("/a1.png", "/a2.png"), detail.get("images"));
        assertEquals(List.of("/d1.png"), detail.get("detailImages"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageDoesNotIncludeImages() {
        Page<Spu> page = new Page<>();
        page.setRecords(List.of(spu(200L, 1)));
        page.setTotal(1);
        when(spuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        Map<String, Object> row = service.page(1, 10, null, null).getRecords().get(0);

        // 列表只用 mainImage：每页 20 个商品各查一次图片表不划算（M49）
        assertFalse(row.containsKey("images"));
        assertFalse(row.containsKey("detailImages"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void mallPageExpandsCategoryDescendantsAndUsesMinPrice() {
        Category root = category(1L, 0L);
        Category child = category(2L, 1L);
        Category grandChild = category(3L, 2L);
        when(categoryMapper.selectList(any())).thenReturn(List.of(root, child, grandChild));
        Page<Spu> page = new Page<>();
        page.setRecords(List.of(spu(200L, 1)));
        page.setTotal(1);
        when(spuMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(skuMapper.selectList(any())).thenReturn(List.of(
                sku(1023L, 200L, "39.00"), sku(1024L, 200L, "29.00")));

        var result = service.mallPage(1, 20, 1L, null);

        assertEquals(new BigDecimal("29.00"), result.getRecords().get(0).get("price"));
        ArgumentCaptor<Wrapper<Spu>> wrapperCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(spuMapper).selectPage(any(Page.class), wrapperCaptor.capture());
        LambdaQueryWrapper<Spu> wrapper = (LambdaQueryWrapper<Spu>) wrapperCaptor.getValue();
        assertTrue(wrapper.getSqlSegment().contains("category_id IN"));
        var values = wrapper.getParamNameValuePairs().values();
        assertTrue(values.containsAll(List.of(1L, 2L, 3L)), String.valueOf(values));
    }

    @Test
    void mallPageWithoutProductsSkipsSkuQuery() {
        Page<Spu> page = new Page<>();
        page.setRecords(List.of());
        page.setTotal(0);
        when(spuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        var result = service.mallPage(1, 20, null, null);

        assertEquals(0L, result.getTotal());
        verifyNoInteractions(skuMapper);
    }

    @Test
    void mallPageKeywordMatchesNameAndSubTitle() {
        stubEmptyMallPage();

        service.mallPage(1, 20, null, "  手机  ", "newest");

        LambdaQueryWrapper<Spu> wrapper = captureMallWrapper();
        String sql = wrapper.getSqlSegment();
        assertTrue(sql.contains("name LIKE"), sql);
        assertTrue(sql.contains("sub_title LIKE"), sql);
        var values = wrapper.getParamNameValuePairs().values();
        assertEquals(2, values.stream().filter("%手机%"::equals).count(), String.valueOf(values));
    }

    @Test
    void mallPageRejectsTooLongKeyword() {
        String keyword = "机".repeat(33);

        BizException ex = assertThrows(BizException.class,
                () -> service.mallPage(1, 20, null, keyword, "newest"));

        assertTrue(ex.getMessage().contains("32"), ex.getMessage());
        verifyNoInteractions(spuMapper);
    }

    @Test
    void mallPageFiltersByMinPriceOnly() {
        stubEmptyMallPage();

        service.mallPage(1, 20, null, null, new BigDecimal("100"), null, "priceAsc");

        LambdaQueryWrapper<Spu> wrapper = captureMallWrapper();
        String sql = wrapper.getSqlSegment();
        // 价格筛选与排序共用「最低成交价」表达式（M31 起含限时折扣子查询）
        assertTrue(sql.contains("MIN(LEAST(s.price"), sql);
        assertTrue(sql.contains("mkt_flash_sale_item"), sql);
        assertTrue(sql.contains(">="), sql);
        assertTrue(wrapper.getParamNameValuePairs().values().contains(new BigDecimal("100")));
    }

    @Test
    void mallPageFiltersByPriceRange() {
        stubEmptyMallPage();

        service.mallPage(1, 20, null, null, new BigDecimal("100"), new BigDecimal("300"), null);

        LambdaQueryWrapper<Spu> wrapper = captureMallWrapper();
        String sql = wrapper.getSqlSegment();
        assertTrue(sql.contains("BETWEEN"), sql);
        var values = wrapper.getParamNameValuePairs().values();
        assertTrue(values.contains(new BigDecimal("100")) && values.contains(new BigDecimal("300")),
                String.valueOf(values));
    }

    @Test
    void mallPageCountsOnceForSameFilterWithinTtl() {
        stubEmptyMallPage();

        service.mallPage(1, 20, null, null);
        service.mallPage(1, 20, null, null);

        // M48-1：同一筛选条件的 COUNT(*) 在 TTL 内只算一次
        verify(spuMapper, times(1)).selectCount(any());
    }

    @Test
    void mallPageSharesCountAcrossSortsAndPages() {
        stubEmptyMallPage();

        service.mallPage(1, 20, null, null, null, null, "newest");
        service.mallPage(3, 20, null, null, null, null, "priceAsc");
        service.mallPage(2, 10, null, null, null, null, "sales");

        // 缓存 key 不含 sort/pageNo/pageSize：翻页与换排序都复用同一次计数
        verify(spuMapper, times(1)).selectCount(any());
    }

    @Test
    void mallPageCountsPerFilterCombination() {
        stubEmptyMallPage();

        service.mallPage(1, 20, null, null);
        service.mallPage(1, 20, null, "手机", "newest");
        service.mallPage(1, 20, null, null, new BigDecimal("100"), null, null);

        // 关键词与价格区间各自的 total 不同，不能串 key
        verify(spuMapper, times(3)).selectCount(any());
    }

    @Test
    void mallPageCountIsScopedByTenant() {
        stubEmptyMallPage();

        TenantContext.call(0L, () -> service.mallPage(1, 20, null, null));
        TenantContext.call(7L, () -> service.mallPage(1, 20, null, null));

        // 两家店的同条件 total 必须各算一次，不能互相复用
        verify(spuMapper, times(2)).selectCount(any());
    }

    @Test
    void mallPageRecountsAfterTtlExpiry() {
        stubEmptyMallPage();
        service.mallPage(1, 20, null, null);

        clock.addAndGet(30_000L);
        service.mallPage(1, 20, null, null);

        verify(spuMapper, times(2)).selectCount(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void mallPageCountWrapperHasNoOrderBy() {
        stubEmptyMallPage();

        service.mallPage(1, 20, null, null, new BigDecimal("100"), null, "priceAsc");

        ArgumentCaptor<Wrapper<Spu>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(spuMapper).selectCount(captor.capture());
        String sql = captor.getValue().getSqlSegment().toUpperCase(java.util.Locale.ROOT);
        // 计数语句不能带排序：价格排序走 last()，MP 的 count 优化去不掉它
        assertFalse(sql.contains("ORDER BY"), sql);
        // 价格区间条件仍要参与计数（口径不变）
        assertTrue(sql.contains("MIN(LEAST(S.PRICE"), sql);
    }

    @Test
    void mallPageCountsEveryRequestWhenCacheDisabled() {
        recreateService(new CatalogCountCache(0L, 512, clock::get));
        stubEmptyMallPage();

        service.mallPage(1, 20, null, null);
        service.mallPage(1, 20, null, null);

        // count-cache-seconds<=0 完全回到旧行为（压测对照用）
        verify(spuMapper, times(2)).selectCount(any());
    }

    @Test
    void mallPageRaisesTotalWhenRecordsExceedCachedCount() {
        // 缓存里是 1（TTL 窗口内刚上架了新商品），取数却已经能看到 3 条
        when(spuMapper.selectCount(any())).thenReturn(1L);
        Page<Spu> page = new Page<>();
        page.setRecords(List.of(spu(1L, 1), spu(2L, 1), spu(3L, 1)));
        when(spuMapper.selectPage(any(Page.class), any())).thenReturn(page);

        PageResult<Map<String, Object>> result = service.mallPage(1, 20, null, null);

        // 不能出现「共 1 件」但返回 3 条自相矛盾的响应
        assertEquals(3L, result.getTotal());

        // 兜底值要回写缓存，下一次请求不该再返回偏小的总数
        assertEquals(3L, service.mallPage(1, 20, null, null).getTotal());
        verify(spuMapper, times(1)).selectCount(any());
    }

    @Test
    void mallPageRejectsReversedPriceRange() {
        BizException ex = assertThrows(BizException.class,
                () -> service.mallPage(1, 20, null, null, new BigDecimal("300"), new BigDecimal("100"), null));

        assertTrue(ex.getMessage().contains("最低价不能高于最高价"), ex.getMessage());
        verifyNoInteractions(spuMapper);
    }

    @Test
    void mallPageRejectsNegativePrice() {
        BizException ex = assertThrows(BizException.class,
                () -> service.mallPage(1, 20, null, null, new BigDecimal("-1"), null, null));

        assertTrue(ex.getMessage().contains("不能为负数"), ex.getMessage());
        verifyNoInteractions(spuMapper);
    }

    @Test
    void mallPageSortsByPriceAscThenId() {
        stubEmptyMallPage();

        service.mallPage(1, 20, null, null, "priceAsc");

        String sql = captureMallWrapper().getSqlSegment();
        assertTrue(sql.contains("ORDER BY"), sql);
        assertTrue(sql.contains("ASC"), sql);
        assertTrue(sql.indexOf("MIN(LEAST(s.price") < sql.lastIndexOf("id DESC"), sql);
    }

    @Test
    void mallPageFallsBackToNewestOnUnknownSort() {
        stubEmptyMallPage();

        service.mallPage(1, 20, null, null, "priceHigh");

        String sql = captureMallWrapper().getSqlSegment();
        assertTrue(sql.contains("ORDER BY"), sql);
        assertTrue(sql.contains("id DESC"), sql);
        assertTrue(!sql.contains("MIN(LEAST(s.price"), sql);
    }

    /** 每个用例一份独立缓存（改 TTL 用 newCatalogCountCache），共用可控时钟。 */
    private CatalogCountCache newCatalogCountCache(long ttlSeconds) {
        CatalogCountCache cache = new CatalogCountCache(ttlSeconds, 512, clock::get);
        return cache;
    }

    private void recreateService(CatalogCountCache cache) {
        catalogCountCache = cache;
        service = new SpuService(spuMapper, skuMapper, categoryMapper, skuReferenceChecker,
                flashSaleService, spuNoService, cache, spuImageService, supplierService);
    }

    private void stubEmptyMallPage() {
        Page<Spu> page = new Page<>();
        page.setRecords(List.of());
        page.setTotal(0);
        when(spuMapper.selectPage(any(Page.class), any())).thenReturn(page);
    }

    @SuppressWarnings("unchecked")
    private LambdaQueryWrapper<Spu> captureMallWrapper() {
        ArgumentCaptor<Wrapper<Spu>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(spuMapper).selectPage(any(Page.class), captor.capture());
        return (LambdaQueryWrapper<Spu>) captor.getValue();
    }

    @Test
    void mallDetailRejectsOfflineProduct() {
        when(spuMapper.selectById(200L)).thenReturn(spu(200L, 0));

        BizException ex = assertThrows(BizException.class, () -> service.mallDetail(200L));
        assertTrue(ex.getMessage().contains("已下架"));
    }

    @Test
    void mallDetailUsesCheapestSkuAsDisplayPrice() {
        when(spuMapper.selectById(200L)).thenReturn(spu(200L, 1));
        when(skuMapper.selectList(any())).thenReturn(List.of(
                sku(1024L, 200L, "29.00"), sku(1023L, 200L, "39.00")));

        Map<String, Object> detail = service.mallDetail(200L);

        assertEquals(new BigDecimal("29.00"), detail.get("price"));
    }

    @Test
    void mallPageCarriesOriginalPriceAndPromotionFlag() {
        Page<Spu> page = new Page<>();
        page.setRecords(List.of(spu(200L, 1)));
        page.setTotal(1);
        when(spuMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(skuMapper.selectList(any())).thenReturn(List.of(
                sku(1023L, 200L, "39.00"), sku(1024L, 200L, "69.00")));
        when(flashSaleService.pricesOf(any())).thenReturn(Map.of(1023L, new FlashSaleService.FlashPrice(
                1023L, 9L, "周末闪促", LocalDateTime.now().minusHours(1), LocalDateTime.now().plusHours(5),
                new BigDecimal("39.00"), new BigDecimal("29.00"), new BigDecimal("29.00"))));

        Map<String, Object> record = service.mallPage(1, 20, null, null, "newest").getRecords().get(0);

        // 成交价取命中 SKU 的促销价，原价仍按最低 SKU 原价，角标由 promotionActive 驱动
        assertEquals(new BigDecimal("29.00"), record.get("price"));
        assertEquals(new BigDecimal("39.00"), record.get("originalPrice"));
        assertEquals(true, record.get("promotionActive"));
    }

    @Test
    void mallDetailExposesPromoPriceAndCountdown() {
        when(spuMapper.selectById(200L)).thenReturn(spu(200L, 1));
        LocalDateTime end = LocalDateTime.now().plusHours(6);
        when(skuMapper.selectList(any())).thenReturn(List.of(sku(1023L, 200L, "39.00")));
        when(flashSaleService.pricesOf(any())).thenReturn(Map.of(1023L, new FlashSaleService.FlashPrice(
                1023L, 9L, "周末闪促", LocalDateTime.now().minusHours(1), end,
                new BigDecimal("39.00"), new BigDecimal("29.00"), new BigDecimal("29.00"))));

        Map<String, Object> detail = service.mallDetail(200L);

        assertEquals(new BigDecimal("29.00"), detail.get("price"));
        assertEquals(new BigDecimal("39.00"), detail.get("originalPrice"));
        assertEquals(true, detail.get("promotionActive"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> skus = (List<Map<String, Object>>) detail.get("skus");
        assertEquals(new BigDecimal("29.00"), skus.get(0).get("price"));
        assertEquals(new BigDecimal("39.00"), skus.get(0).get("originPrice"));
        assertEquals(new BigDecimal("29.00"), skus.get(0).get("promoPrice"));
        assertEquals(end, skus.get(0).get("flashSaleEndTime"));
        assertEquals("周末闪促", skus.get(0).get("flashSaleName"));
    }

    @Test
    void updateStatusRejectsMissingAndIllegalValue() {
        when(spuMapper.selectById(200L)).thenReturn(null);
        assertThrows(BizException.class, () -> service.updateStatus(200L, 1));

        when(spuMapper.selectById(200L)).thenReturn(spu(200L, 0));
        BizException ex = assertThrows(BizException.class, () -> service.updateStatus(200L, 9));
        assertEquals("非法状态值", ex.getMessage());
        verify(spuMapper, never()).updateById(any(Spu.class));
    }

    @Test
    void updateStatusPersistsValidStatus() {
        Spu spu = spu(200L, 0);
        when(spuMapper.selectById(200L)).thenReturn(spu);

        service.updateStatus(200L, 1);

        assertEquals(1, spu.getStatus());
        verify(spuMapper).updateById(spu);
    }

    private SpuCreateRequest.SkuItem skuItem(String name, String price, int stock) {
        SpuCreateRequest.SkuItem item = new SpuCreateRequest.SkuItem();
        item.setName(name);
        item.setPrice(new BigDecimal(price));
        item.setStock(stock);
        return item;
    }

    private Spu spu(Long id, int status) {
        Spu spu = new Spu();
        spu.setId(id);
        spu.setName("新疆灰枣");
        spu.setCategoryId(142L);
        spu.setMainImage("/goods/dates.svg");
        spu.setStatus(status);
        spu.setScore(new BigDecimal("4.5"));
        spu.setCommentCount(3);
        return spu;
    }

    private Sku sku(Long id, Long spuId, String price) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setSpuId(spuId);
        sku.setName("SKU-" + id);
        sku.setPrice(new BigDecimal(price));
        sku.setStock(10);
        sku.setStatus(1);
        return sku;
    }

    private Category category(Long id, Long parentId) {
        Category category = new Category();
        category.setId(id);
        category.setParentId(parentId);
        return category;
    }

    // ------------------------------------------------------------------ 编辑商品

    @Test
    void updateRewritesSpuFieldsAndSkus() {
        Spu spu = spu(1L);
        when(spuMapper.selectById(1L)).thenReturn(spu);
        Sku kept = sku(11L, "旧规格", "10.00", 5);
        Sku removed = sku(12L, "待删规格", "20.00", 3);
        when(skuMapper.selectList(any())).thenReturn(List.of(kept, removed));
        when(skuReferenceChecker.isReferencedByOrder(12L)).thenReturn(false);

        SpuUpdateRequest request = updateRequest(List.of(
                existingItem(11L, "新规格", "88.00", 1),
                newItem("新增规格", "99.00", 30, 1)));

        service.update(1L, request);

        assertEquals("改名后的商品", spu.getName());
        assertEquals(88L, spu.getCategoryId());
        assertEquals("新规格", kept.getName());
        assertEquals(new BigDecimal("88.00"), kept.getPrice());
        assertEquals(1, kept.getStatus());
        assertEquals(5, kept.getStock());
        ArgumentCaptor<Sku> inserted = ArgumentCaptor.forClass(Sku.class);
        verify(skuMapper).insert(inserted.capture());
        assertEquals("新增规格", inserted.getValue().getName());
        assertEquals(30, inserted.getValue().getStock());
        assertEquals(1L, inserted.getValue().getSpuId());
        verify(skuMapper).deleteById(12L);
        verify(spuMapper).updateById(spu);
    }

    @Test
    void updateKeepsStockOfExistingSku() {
        when(spuMapper.selectById(1L)).thenReturn(spu(1L));
        Sku kept = sku(11L, "规格", "10.00", 8);
        when(skuMapper.selectList(any())).thenReturn(List.of(kept));

        SpuUpdateRequest.SkuItem item = existingItem(11L, "规格", "12.00", 1);
        item.setStock(999);
        service.update(1L, updateRequest(List.of(item)));

        assertEquals(8, kept.getStock());
    }

    @Test
    void updateRejectsDeletingSkuWithOrders() {
        when(spuMapper.selectById(1L)).thenReturn(spu(1L));
        Sku sold = sku(12L, "已卖出规格", "20.00", 3);
        when(skuMapper.selectList(any())).thenReturn(List.of(sold));
        when(skuReferenceChecker.isReferencedByOrder(12L)).thenReturn(true);

        BizException ex = assertThrows(BizException.class,
                () -> service.update(1L, updateRequest(List.of(newItem("另一个", "9.00", 1, 1)))));

        assertTrue(ex.getMessage().contains("不能删除"));
        verify(skuMapper, never()).deleteById(12L);
    }

    @Test
    void updateRejectsForeignSkuAndDuplicateId() {
        when(spuMapper.selectById(1L)).thenReturn(spu(1L));
        when(skuMapper.selectList(any())).thenReturn(List.of(sku(11L, "规格", "10.00", 5)));

        BizException foreign = assertThrows(BizException.class,
                () -> service.update(1L, updateRequest(List.of(existingItem(99L, "越权", "10.00", 1)))));
        assertTrue(foreign.getMessage().contains("不属于该商品"));

        BizException duplicated = assertThrows(BizException.class, () -> service.update(1L,
                updateRequest(List.of(existingItem(11L, "A", "10.00", 1),
                        existingItem(11L, "B", "10.00", 1)))));
        assertTrue(duplicated.getMessage().contains("重复"));
    }

    @Test
    void updateRejectsMissingSpu() {
        when(spuMapper.selectById(9L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class,
                () -> service.update(9L, updateRequest(List.of(newItem("规格", "10.00", 1, 1)))));

        assertEquals(404, ex.getCode());
        verify(spuMapper, never()).updateById(any(Spu.class));
    }

    @Test
    void updateDisablesSkuThroughStatus() {
        when(spuMapper.selectById(1L)).thenReturn(spu(1L));
        Sku sku = sku(11L, "规格", "10.00", 5);
        when(skuMapper.selectList(any())).thenReturn(List.of(sku));

        service.update(1L, updateRequest(List.of(existingItem(11L, "规格", "10.00", 0))));

        assertEquals(0, sku.getStatus());
    }

    private Spu spu(Long id) {
        Spu spu = new Spu();
        spu.setId(id);
        spu.setName("原商品");
        spu.setCategoryId(1L);
        spu.setStatus(1);
        return spu;
    }

    private Sku sku(Long id, String name, String price, int stock) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setSpuId(1L);
        sku.setName(name);
        sku.setPrice(new BigDecimal(price));
        sku.setStock(stock);
        sku.setStatus(1);
        return sku;
    }

    private SpuUpdateRequest updateRequest(List<SpuUpdateRequest.SkuItem> skus) {
        SpuUpdateRequest request = new SpuUpdateRequest();
        request.setName("改名后的商品");
        request.setCategoryId(88L);
        request.setSubTitle("新副标题");
        request.setSkus(skus);
        return request;
    }

    private SpuUpdateRequest.SkuItem existingItem(Long id, String name, String price, int status) {
        SpuUpdateRequest.SkuItem item = new SpuUpdateRequest.SkuItem();
        item.setId(id);
        item.setName(name);
        item.setPrice(new BigDecimal(price));
        item.setStatus(status);
        return item;
    }

    private SpuUpdateRequest.SkuItem newItem(String name, String price, int stock, int status) {
        SpuUpdateRequest.SkuItem item = new SpuUpdateRequest.SkuItem();
        item.setName(name);
        item.setPrice(new BigDecimal(price));
        item.setStock(stock);
        item.setStatus(status);
        return item;
    }
}
