package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.product.dto.CategoryTreeNode;
import com.yichen.mall.product.service.CategoryService;
import com.yichen.mall.product.service.SpuService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "买家商品目录", description = "买家前台免登录的商品分类树与商品浏览接口，只返回启用分类与上架商品")
@RestController
@RequestMapping("/api/mall")
public class MallCatalogController {

    private final CategoryService categoryService;
    private final SpuService spuService;

    public MallCatalogController(CategoryService categoryService, SpuService spuService) {
        this.categoryService = categoryService;
        this.spuService = spuService;
    }

    @Operation(summary = "分类树", description = "只返回 status=1 的启用分类，按父子结构嵌套")
    @GetMapping("/categories")
    public R<List<CategoryTreeNode>> categories() {
        return R.ok(categoryService.mallTree());
    }

    /**
     * 商品分页：支持分类筛选、关键词与排序，仅上架商品。
     *
     * <p>{@code sort=sales} 按销量倒序（首页热销推荐用），其余情况按上新倒序。
     */
    @Operation(summary = "商品分页",
            description = "只返回上架商品；按分类筛选会自动包含全部子分类。每项带 price（最低 SKU 价）、"
                    + "score、commentCount、soldCount。默认按上新（id 倒序），sort=sales 按销量倒序")
    @GetMapping("/spus")
    public R<PageResult<Map<String, Object>>> spus(
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，默认 20，上限 100")
            @RequestParam(defaultValue = "20") long pageSize,
            @Parameter(description = "分类 ID，自动包含其全部子分类")
            @RequestParam(required = false) Long categoryId,
            @Parameter(description = "商品名称关键词，模糊匹配")
            @RequestParam(required = false) String keyword,
            @Parameter(description = "排序：sales=按销量倒序；其他或留空=按上新倒序")
            @RequestParam(required = false) String sort) {
        return R.ok(spuService.mallPage(pageNo, pageSize, categoryId, keyword, sort));
    }

    @Operation(summary = "商品详情", description = "含 SKU 列表；下架商品返回业务错误")
    @GetMapping("/spus/{id}")
    public R<Map<String, Object>> detail(@PathVariable Long id) {
        return R.ok(spuService.mallDetail(id));
    }
}
