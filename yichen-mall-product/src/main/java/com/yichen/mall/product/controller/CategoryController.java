package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.product.dto.CategoryCreateRequest;
import com.yichen.mall.product.dto.CategoryTreeNode;
import com.yichen.mall.product.dto.CategoryUpdateRequest;
import com.yichen.mall.product.service.CategoryService;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 商品分类管理接口。
 */
@Tag(name = "商品分类（管理端）", description = "分类的新增、修改、删除与树形查询，仅 ADMIN")
@RestController
@RequestMapping("/api/admin/categories")
public class CategoryController {

    private final CategoryService categoryService;

    public CategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    @Operation(summary = "新建分类",
            description = "请求体校验名称、父级与排序；返回新分类 id。父级不存在、层级或成环非法时报业务错误")
    @PostMapping
    public R<Long> create(@Valid @RequestBody CategoryCreateRequest request) {
        return R.ok(categoryService.create(request));
    }

    @Operation(summary = "修改分类",
            description = "按请求体 id 更新名称/父级/排序；改名不回刷历史订单里的商品分类快照")
    @PutMapping
    public R<Void> update(@Valid @RequestBody CategoryUpdateRequest request) {
        categoryService.update(request);
        return R.ok();
    }

    @Operation(summary = "删除分类",
            description = "逻辑删除；分类下仍挂有商品、或仍有子分类时拒绝，避免商品落在已删分类里")
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        categoryService.delete(id);
        return R.ok();
    }

    @Operation(summary = "分类树",
            description = "返回完整分类树（同级按 sortNo、id 排序），管理端下拉与商品编辑取父级用")
    @GetMapping("/tree")
    public R<List<CategoryTreeNode>> tree() {
        return R.ok(categoryService.tree());
    }
}
