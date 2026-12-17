package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Category;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.CategoryMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 分类删除保护：有子分类、有商品时拒绝，空分类可删。
 */
class CategoryServiceTest {

    private CategoryMapper categoryMapper;
    private SpuMapper spuMapper;
    private CategoryService service;

    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Category.class);
        TableInfoHelper.initTableInfo(assistant, Spu.class);
    }

    @BeforeEach
    void setUp() {
        categoryMapper = mock(CategoryMapper.class);
        spuMapper = mock(SpuMapper.class);
        service = new CategoryService(categoryMapper, spuMapper);
    }

    @Test
    void deleteRejectsCategoryWithChildren() {
        when(categoryMapper.selectCount(any())).thenReturn(2L);

        BizException ex = assertThrows(BizException.class, () -> service.delete(9L));

        assertTrue(ex.getMessage().contains("子分类"));
        verify(categoryMapper, never()).deleteById(9L);
    }

    @Test
    void deleteRejectsCategoryWithProducts() {
        when(categoryMapper.selectCount(any())).thenReturn(0L);
        when(spuMapper.selectCount(any())).thenReturn(3L);

        BizException ex = assertThrows(BizException.class, () -> service.delete(9L));

        assertTrue(ex.getMessage().contains("3 个商品"));
        verify(categoryMapper, never()).deleteById(9L);
    }

    @Test
    void deleteRemovesEmptyCategory() {
        when(categoryMapper.selectCount(any())).thenReturn(0L);
        when(spuMapper.selectCount(any())).thenReturn(0L);

        assertDoesNotThrow(() -> service.delete(9L));

        verify(categoryMapper).deleteById(9L);
    }
}
