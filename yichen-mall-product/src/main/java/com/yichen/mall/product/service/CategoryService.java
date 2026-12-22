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

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 商品分类服务。
 */
@Service
public class CategoryService {

    private static final long ROOT_PARENT_ID = 0L;

    private final CategoryMapper categoryMapper;
    private final SpuMapper spuMapper;

    public CategoryService(CategoryMapper categoryMapper, SpuMapper spuMapper) {
        this.categoryMapper = categoryMapper;
        this.spuMapper = spuMapper;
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
    }

    /**
     * 买家前台分类树：仅启用（status=1）分类，按 sort 升序。
     */
    public List<CategoryTreeNode> mallTree() {
        List<Category> all = categoryMapper.selectList(new LambdaQueryWrapper<Category>()
                .eq(Category::getStatus, 1)
                .orderByAsc(Category::getSort));
        Map<Long, List<CategoryTreeNode>> byParent = all.stream()
                .map(this::toNode)
                .collect(Collectors.groupingBy(CategoryTreeNode::getParentId));
        return buildSubTree(byParent, ROOT_PARENT_ID);
    }

    /**
     * 全量分类树（按 sort 升序）。
     */
    public List<CategoryTreeNode> tree() {
        List<Category> all = categoryMapper.selectList(new LambdaQueryWrapper<Category>()
                .orderByAsc(Category::getSort));
        Map<Long, List<CategoryTreeNode>> byParent = all.stream()
                .map(this::toNode)
                .collect(Collectors.groupingBy(CategoryTreeNode::getParentId));
        return buildSubTree(byParent, ROOT_PARENT_ID);
    }

    private List<CategoryTreeNode> buildSubTree(Map<Long, List<CategoryTreeNode>> byParent, long parentId) {
        List<CategoryTreeNode> nodes = byParent.getOrDefault(parentId, List.of()).stream()
                .sorted(Comparator.comparing(CategoryTreeNode::getSort))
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
