package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.product.dto.CategoryCreateRequest;
import com.yichen.mall.product.dto.CategoryTreeNode;
import com.yichen.mall.product.dto.CategoryUpdateRequest;
import com.yichen.mall.product.service.CategoryService;
import jakarta.validation.Valid;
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
@RestController
@RequestMapping("/api/admin/categories")
public class CategoryController {

    private final CategoryService categoryService;

    public CategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    @PostMapping
    public R<Long> create(@Valid @RequestBody CategoryCreateRequest request) {
        return R.ok(categoryService.create(request));
    }

    @PutMapping
    public R<Void> update(@Valid @RequestBody CategoryUpdateRequest request) {
        categoryService.update(request);
        return R.ok();
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        categoryService.delete(id);
        return R.ok();
    }

    @GetMapping("/tree")
    public R<List<CategoryTreeNode>> tree() {
        return R.ok(categoryService.tree());
    }
}
