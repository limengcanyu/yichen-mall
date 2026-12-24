package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.CategoryCreateRequest;
import com.yichen.mall.product.dto.CategoryTreeNode;
import com.yichen.mall.product.dto.CategoryUpdateRequest;
import com.yichen.mall.product.entity.Category;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.CategoryMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 分类删除保护与分类树：读路径走 {@link CategoryTreeCache}（M48-3），写路径主动失效。
 */
class CategoryServiceTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);

    private CategoryMapper categoryMapper;
    private SpuMapper spuMapper;
    private CategoryTreeCache categoryTreeCache;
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
        categoryTreeCache = new CategoryTreeCache(60, 16, now::get);
        service = new CategoryService(categoryMapper, spuMapper, categoryTreeCache);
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

    @Test
    void createRejectsMissingParent() {
        CategoryCreateRequest request = new CategoryCreateRequest();
        request.setName("茶具");
        request.setParentId(77L);
        when(categoryMapper.selectById(77L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.create(request));

        assertTrue(ex.getMessage().contains("父分类不存在"));
        verify(categoryMapper, never()).insert(any(Category.class));
    }

    @Test
    void createUnderRootDefaultsSortAndStatus() {
        CategoryCreateRequest request = new CategoryCreateRequest();
        request.setName("茶具");
        request.setParentId(0L);

        service.create(request);

        ArgumentCaptor<Category> captor = ArgumentCaptor.forClass(Category.class);
        verify(categoryMapper).insert(captor.capture());
        Category saved = captor.getValue();
        assertEquals("茶具", saved.getName());
        assertEquals(0L, saved.getParentId());
        assertEquals(0, saved.getSort());
        assertEquals(1, saved.getStatus());
    }

    @Test
    void createUnderChildParentChecksExistence() {
        CategoryCreateRequest request = new CategoryCreateRequest();
        request.setName("紫砂");
        request.setParentId(5L);
        request.setSort(9);
        Category parent = new Category();
        parent.setId(5L);
        when(categoryMapper.selectById(5L)).thenReturn(parent);

        service.create(request);

        ArgumentCaptor<Category> captor = ArgumentCaptor.forClass(Category.class);
        verify(categoryMapper).insert(captor.capture());
        assertEquals(5L, captor.getValue().getParentId());
        assertEquals(9, captor.getValue().getSort());
    }

    @Test
    void updateRejectsMissingCategory() {
        CategoryUpdateRequest request = new CategoryUpdateRequest();
        request.setId(9L);
        request.setName("茶具");
        when(categoryMapper.selectById(9L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.update(request));

        assertTrue(ex.getMessage().contains("分类不存在"));
        verify(categoryMapper, never()).updateById(any(Category.class));
    }

    @Test
    void updateKeepsSortAndStatusWhenNull() {
        Category existing = new Category();
        existing.setId(9L);
        existing.setName("旧名");
        existing.setSort(3);
        existing.setStatus(1);
        when(categoryMapper.selectById(9L)).thenReturn(existing);
        CategoryUpdateRequest request = new CategoryUpdateRequest();
        request.setId(9L);
        request.setName("新名");

        service.update(request);

        ArgumentCaptor<Category> captor = ArgumentCaptor.forClass(Category.class);
        verify(categoryMapper).updateById(captor.capture());
        assertEquals("新名", captor.getValue().getName());
        assertEquals(3, captor.getValue().getSort());
        assertEquals(1, captor.getValue().getStatus());
    }

    @Test
    void mallTreeNestsChildrenBySort() {
        Category root = category(1L, "茶具", 0L, 2);
        Category big = category(3L, "大杯", 1L, 5);
        Category small = category(2L, "小杯", 1L, 1);
        when(categoryMapper.selectList(any())).thenReturn(List.of(root, big, small));

        List<CategoryTreeNode> tree = service.mallTree();

        assertEquals(1, tree.size());
        CategoryTreeNode node = tree.get(0);
        assertEquals("茶具", node.getName());
        assertEquals(2, node.getChildren().size());
        assertEquals("小杯", node.getChildren().get(0).getName());
        assertEquals("大杯", node.getChildren().get(1).getName());
    }

    @Test
    void treeReturnsEmptyWhenNoCategory() {
        when(categoryMapper.selectList(any())).thenReturn(List.of());

        assertTrue(service.tree().isEmpty());
        assertTrue(service.mallTree().isEmpty());
    }

    @Test
    void mallTreeReusesCategoryCache() {
        when(categoryMapper.selectList(any())).thenReturn(List.of(category(1L, "茶具", 0L, 1)));

        service.mallTree();
        service.mallTree();

        verify(categoryMapper, times(1)).selectList(any());
    }

    @Test
    void treeAndMallTreeShareOneLoad() {
        Category online = category(1L, "茶具", 0L, 1);
        Category offline = category(2L, "停用分类", 0L, 2);
        offline.setStatus(0);
        when(categoryMapper.selectList(any())).thenReturn(List.of(online, offline));

        assertEquals(2, service.tree().size());
        assertEquals(1, service.mallTree().size());

        // 两个接口口径不同，但只回源一次
        verify(categoryMapper, times(1)).selectList(any());
    }

    @Test
    void writePathsInvalidateCategoryCache() {
        when(categoryMapper.selectList(any())).thenReturn(List.of(category(1L, "茶具", 0L, 1)));

        service.mallTree();
        assertEquals(1, categoryTreeCache.size());

        CategoryUpdateRequest update = new CategoryUpdateRequest();
        update.setId(1L);
        update.setName("茶器");
        when(categoryMapper.selectById(1L)).thenReturn(category(1L, "茶具", 0L, 1));
        service.update(update);
        // 写路径把缓存清空，下一次读必须回源
        assertEquals(0, categoryTreeCache.size());

        service.mallTree();
        assertEquals(1, categoryTreeCache.size());
        verify(categoryMapper, times(2)).selectList(any());
    }

    @Test
    void cacheExpiresAfterTtlAndReloads() {
        when(categoryMapper.selectList(any())).thenReturn(List.of(category(1L, "茶具", 0L, 1)));

        service.mallTree();
        now.addAndGet(61_000L);
        service.mallTree();

        verify(categoryMapper, times(2)).selectList(any());
    }

    private static Category category(Long id, String name, Long parentId, int sort) {
        Category category = new Category();
        category.setId(id);
        category.setName(name);
        category.setParentId(parentId);
        category.setSort(sort);
        category.setStatus(1);
        return category;
    }
}
