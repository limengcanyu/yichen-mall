package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.SpuCreateRequest;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
        service = new SpuService(spuMapper, skuMapper, categoryMapper);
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
        ArgumentCaptor<Page<Spu>> pageCaptor = ArgumentCaptor.forClass(Page.class);
        verify(spuMapper).selectPage(pageCaptor.capture(), any());
        assertEquals(1L, pageCaptor.getValue().getCurrent());
        assertEquals(100L, pageCaptor.getValue().getSize());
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
}
