package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.product.dto.CategoryTreeNode;
import com.yichen.mall.product.service.CategoryService;
import com.yichen.mall.product.service.SpuService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 买家前台 · 商品目录公开接口（无需登录）。
 *
 * <p>仅返回启用分类与已上架商品，与管理端 {@code /api/admin/**} 完全隔离。
 */
@RestController
@RequestMapping("/api/mall")
public class MallCatalogController {

    private final CategoryService categoryService;
    private final SpuService spuService;

    public MallCatalogController(CategoryService categoryService, SpuService spuService) {
        this.categoryService = categoryService;
        this.spuService = spuService;
    }

    /** 分类树（仅启用）。 */
    @GetMapping("/categories")
    public R<List<CategoryTreeNode>> categories() {
        return R.ok(categoryService.mallTree());
    }

    /** 商品分页：支持分类筛选与关键词，仅上架商品。 */
    @GetMapping("/spus")
    public R<PageResult<Map<String, Object>>> spus(
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "20") long pageSize,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String keyword) {
        return R.ok(spuService.mallPage(pageNo, pageSize, categoryId, keyword));
    }

    /** 商品详情（含 SKU 列表，仅上架商品）。 */
    @GetMapping("/spus/{id}")
    public R<Map<String, Object>> detail(@PathVariable Long id) {
        return R.ok(spuService.mallDetail(id));
    }
}
