package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.product.dto.SpuCreateRequest;
import com.yichen.mall.product.dto.SpuStatusRequest;
import com.yichen.mall.product.dto.SpuUpdateRequest;
import com.yichen.mall.product.service.SpuService;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 商品 SPU 管理接口。
 */
@Tag(name = "商品 SPU（管理端）", description = "SPU 新建、分页、详情、修改与上下架，仅 ADMIN")
@RestController
@RequestMapping("/api/admin/spus")
public class SpuController {

    private final SpuService spuService;

    public SpuController(SpuService spuService) {
        this.spuService = spuService;
    }

    @Operation(summary = "新建 SPU",
            description = "主信息与 SKU 一并落库，SKU 初始库存同时写库存流水；返回新 SPU id")
    @PostMapping
    public R<Long> create(@Valid @RequestBody SpuCreateRequest request) {
        return R.ok(spuService.create(request));
    }

    @Operation(summary = "SPU 分页",
            description = "pageNo 从 1 起、pageSize 默认 10；categoryId 精确筛选、name 模糊匹配、"
                    + "spuNo 精确匹配（商品编码，不模糊）；每项带商品编码、最低 SKU 价、销量与上下架状态")
    @GetMapping
    public R<PageResult<Map<String, Object>>> page(
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String name,
            @RequestParam(required = false) String spuNo) {
        return R.ok(spuService.page(pageNo, pageSize, categoryId, name, spuNo));
    }

    @Operation(summary = "SPU 详情",
            description = "返回主信息、图片与 SKU 列表（含库存、锁定库存、可售量）；SPU 不存在报业务错误")
    @GetMapping("/{id}")
    public R<Map<String, Object>> detail(@PathVariable Long id) {
        return R.ok(spuService.detail(id));
    }

    @Operation(summary = "修改 SPU",
            description = "按路径 id 更新主信息与 SKU；上下架请走专用接口，改价不影响历史订单快照")
    @PutMapping("/{id}")
    public R<Void> update(@PathVariable Long id, @Valid @RequestBody SpuUpdateRequest request) {
        spuService.update(id, request);
        return R.ok();
    }

    @Operation(summary = "上下架 SPU",
            description = "status 1 上架 / 0 下架。下架后买家列表与详情不可见，已有购物车结算会被拒绝")
    @PutMapping("/{id}/status")
    public R<Void> updateStatus(@PathVariable Long id, @Valid @RequestBody SpuStatusRequest request) {
        spuService.updateStatus(id, request.getStatus());
        return R.ok();
    }
}
