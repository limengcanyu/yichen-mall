package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.SkuOptionView;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 管理端 SKU 选项（M62）：关键词归一、超长拒绝、商品名命中、空结果不查商品表。
 */
class SkuQueryServiceTest {

    private SkuMapper skuMapper;
    private SpuMapper spuMapper;
    private SkuQueryService service;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant =
                new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Sku.class);
        TableInfoHelper.initTableInfo(assistant, Spu.class);
    }

    @BeforeEach
    void setUp() {
        skuMapper = mock(SkuMapper.class);
        spuMapper = mock(SpuMapper.class);
        service = new SkuQueryService(skuMapper, spuMapper);
    }

    private static Sku sku(long id, long spuId, String skuNo, String name, int stock, int locked) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setSpuId(spuId);
        sku.setSkuNo(skuNo);
        sku.setName(name);
        sku.setStock(stock);
        sku.setLockedStock(locked);
        sku.setStatus(1);
        return sku;
    }

    private static Spu spu(long id, String name) {
        Spu spu = new Spu();
        spu.setId(id);
        spu.setName(name);
        return spu;
    }

    @SuppressWarnings("unchecked")
    private void stubPage(List<Sku> records, long total) {
        when(skuMapper.selectPage(any(), any())).thenAnswer(inv -> {
            Page<Sku> page = inv.getArgument(0);
            page.setRecords(records);
            page.setTotal(total);
            return page;
        });
    }

    @Test
    void optionsWithoutKeywordListsAll() {
        stubPage(List.of(sku(1000, 100, "SP000100-1000", "曜石黑", 120, 3)), 1);
        when(spuMapper.selectBatchIds(any())).thenReturn(List.of(spu(100, "星辰 X5 Pro 5G 手机")));

        PageResult<SkuOptionView> result = service.options(null, 0, 0);

        assertEquals(1L, result.getTotal());
        SkuOptionView row = result.getRecords().get(0);
        assertEquals(1000L, row.id());
        assertEquals("SP000100-1000", row.skuNo());
        assertEquals("星辰 X5 Pro 5G 手机", row.spuName());
        assertEquals(120, row.stock());
        assertEquals(3, row.lockedStock());
        verify(spuMapper, never()).selectList(any());
    }

    @Test
    void optionsMatchBySpuNameThroughSpuIds() {
        when(spuMapper.selectList(any())).thenReturn(List.of(spu(100, "星辰 X5 Pro 5G 手机")));
        stubPage(List.of(sku(1001, 100, "SP000100-1001", "星河银", 82, 0)), 1);
        when(spuMapper.selectBatchIds(any())).thenReturn(List.of(spu(100, "星辰 X5 Pro 5G 手机")));

        PageResult<SkuOptionView> result = service.options("  星辰  ", 1, 20);

        assertEquals("星河银", result.getRecords().get(0).skuName());
        verify(spuMapper).selectList(any());
    }

    @Test
    void optionsRejectTooLongKeyword() {
        BizException e = assertThrows(BizException.class,
                () -> service.options("x".repeat(33), 1, 20));
        assertTrue(e.getMessage().contains("32"));
        verify(skuMapper, never()).selectPage(any(), any());
    }

    @Test
    void optionsWithNoSpuHitStillQueriesSku() {
        when(spuMapper.selectList(any())).thenReturn(List.of());
        stubPage(List.of(), 0);

        PageResult<SkuOptionView> result = service.options("SP", 1, 20);

        assertEquals(0L, result.getTotal());
        assertTrue(result.getRecords().isEmpty());
        verify(spuMapper, never()).selectBatchIds(any());
    }

    @Test
    void optionsToleratesMissingStockAndStatus() {
        Sku bare = sku(1002, 100, "SP000100-1002", "空库存行", 0, 0);
        bare.setStock(null);
        bare.setLockedStock(null);
        stubPage(List.of(bare), 1);
        when(spuMapper.selectBatchIds(eq(List.of(100L)))).thenReturn(List.of());

        SkuOptionView row = service.options(null, 1, 20).getRecords().get(0);

        assertEquals(0, row.stock());
        assertEquals(0, row.lockedStock());
        assertNull(row.spuName());
    }
}
