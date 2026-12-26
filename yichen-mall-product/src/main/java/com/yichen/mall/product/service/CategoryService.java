package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.CategoryCreateRequest;
import com.yichen.mall.product.dto.CategoryTreeNode;
import com.yichen.mall.product.dto.CategoryUpdateRequest;
import com.yichen.mall.product.entity.Category;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.CategoryMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 商品分类服务。
 *
 * <p>M48-3 起分类树的读路径走 {@link CategoryTreeCache}：缓存「当前租户全部分类」一份，
 * 买家树在内存里过滤 {@code status=1}、管理端树用全量，建树仍然每次现算（节点可变，不共享）。
 * 三个写路径（新建/修改/删除）结束后主动 {@code invalidate()}，单实例下改完立即生效；
 * 关闭缓存（{@code yichen.mall.category.tree-cache-seconds<=0}）即回到每次查表的旧行为。
 */
@Service
public class CategoryService {

    private static final long ROOT_PARENT_ID = 0L;

    private final CategoryMapper categoryMapper;
    private final SpuMapper spuMapper;
    private final CategoryTreeCache categoryTreeCache;

    public CategoryService(CategoryMapper categoryMapper, SpuMapper spuMapper, CategoryTreeCache categoryTreeCache) {
        this.categoryMapper = categoryMapper;
        this.spuMapper = spuMapper;
        this.categoryTreeCache = categoryTreeCache;
    }

    public Long create(CategoryCreateRequest request) {
        if (request.getParentId() != null && request.getParentId() != ROOT_PARENT_ID) {
            Category parent = categoryMapper.selectById(request.getParentId());
            if (parent == null) {
                throw new BizException("父分类不存在");
            }
        }
        Category category = new Category();
        category.setName(request.getName());
        category.setParentId(request.getParentId() == null ? ROOT_PARENT_ID : request.getParentId());
        category.setSort(request.getSort() == null ? 0 : request.getSort());
        category.setStatus(1);
        category.setTenantId(TenantContext.getTenantId());
        categoryMapper.insert(category);
        categoryTreeCache.invalidate();
        return category.getId();
    }

    public void update(CategoryUpdateRequest request) {
        Category category = categoryMapper.selectById(request.getId());
        if (category == null) {
            throw new BizException("分类不存在");
        }
        category.setName(request.getName());
        if (request.getSort() != null) {
            category.setSort(request.getSort());
        }
        if (request.getStatus() != null) {
            category.setStatus(request.getStatus());
        }
        categoryMapper.updateById(category);
        categoryTreeCache.invalidate();
    }

    public void delete(Long id) {
        long childCount = categoryMapper.selectCount(new LambdaQueryWrapper<Category>()
                .eq(Category::getParentId, id));
        if (childCount > 0) {
            throw new BizException("请先删除子分类");
        }
        long spuCount = spuMapper.selectCount(new LambdaQueryWrapper<Spu>()
                .eq(Spu::getCategoryId, id));
        if (spuCount > 0) {
            throw new BizException("该分类下还有 " + spuCount + " 个商品，请先移走或删除商品");
        }
        categoryMapper.deleteById(id);
        categoryTreeCache.invalidate();
    }

    /**
     * 买家前台分类树：仅启用（status=1）分类，按 sort 升序。
     */
    public List<CategoryTreeNode> mallTree() {
        List<Category> all = allCategories().stream()
                .filter(category -> Integer.valueOf(1).equals(category.getStatus()))
                .toList();
        return buildTree(all);
    }

    /**
     * 全量分类树（按 sort 升序）。
     */
    public List<CategoryTreeNode> tree() {
        return buildTree(allCategories());
    }

    /**
     * 某分类及其全部后代分类的 ID（含自身，去重保序）。
     *
     * <p>M62 盘点「按分类」选范围用：分类挂在 SPU 上，选一个父分类要把它下面所有子分类的
     * 商品都算进来，否则盘点范围会漏货。走 {@link CategoryTreeCache} 的同一份全量数据，
     * 不额外查表；分类不存在直接报错，避免「范围选错却生成一张空单」。
     */
    public List<Long> subtreeIds(Long categoryId) {
        if (categoryId == null) {
            throw new BizException("请选择分类");
        }
        List<Category> all = allCategories();
        boolean exists = all.stream().anyMatch(category -> Objects.equals(category.getId(), categoryId));
        if (!exists) {
            throw new BizException("分类不存在：" + categoryId);
        }
        Set<Long> ids = new LinkedHashSet<>();
        ids.add(categoryId);
        Deque<Long> pending = new ArrayDeque<>();
        pending.add(categoryId);
        while (!pending.isEmpty()) {
            Long parent = pending.poll();
            for (Category category : all) {
                if (Objects.equals(category.getParentId(), parent) && ids.add(category.getId())) {
                    pending.add(category.getId());
                }
            }
        }
        return List.copyOf(ids);
    }

    /**
     * 当前租户的全部分类（含停用），走本地缓存；买家树与管理端树共用这一份。
     */
    private List<Category> allCategories() {
        return categoryTreeCache.all(TenantContext.getTenantId(), () -> categoryMapper.selectList(
                new LambdaQueryWrapper<Category>()
                        .orderByAsc(Category::getSort)
                        .orderByAsc(Category::getId)));
    }

    private List<CategoryTreeNode> buildTree(List<Category> all) {
        Map<Long, List<CategoryTreeNode>> byParent = all.stream()
                .map(this::toNode)
                .collect(Collectors.groupingBy(CategoryTreeNode::getParentId));
        return buildSubTree(byParent, ROOT_PARENT_ID);
    }

    private List<CategoryTreeNode> buildSubTree(Map<Long, List<CategoryTreeNode>> byParent, long parentId) {
        List<CategoryTreeNode> nodes = byParent.getOrDefault(parentId, List.of()).stream()
                .sorted(Comparator.comparing(CategoryTreeNode::getSort, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(CategoryTreeNode::getId))
                .peek(node -> node.setChildren(buildSubTree(byParent, node.getId())))
                .toList();
        return nodes;
    }

    private CategoryTreeNode toNode(Category category) {
        CategoryTreeNode node = new CategoryTreeNode();
        node.setId(category.getId());
        node.setParentId(category.getParentId());
        node.setName(category.getName());
        node.setSort(category.getSort());
        node.setStatus(category.getStatus());
        return node;
    }
}
