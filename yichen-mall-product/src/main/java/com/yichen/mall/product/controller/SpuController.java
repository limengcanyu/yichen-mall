package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.product.dto.SpuCreateRequest;
import com.yichen.mall.product.dto.SpuStatusRequest;
import com.yichen.mall.product.dto.SpuUpdateRequest;
import com.yichen.mall.product.service.SpuService;
import jakarta.validation.Valid;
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
@RestController
@RequestMapping("/api/admin/spus")
public class SpuController {

    private final SpuService spuService;

    public SpuController(SpuService spuService) {
        this.spuService = spuService;
    }

    @PostMapping
    public R<Long> create(@Valid @RequestBody SpuCreateRequest request) {
        return R.ok(spuService.create(request));
    }

    @GetMapping
    public R<PageResult<Map<String, Object>>> page(
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String name) {
        return R.ok(spuService.page(pageNo, pageSize, categoryId, name));
    }

    @GetMapping("/{id}")
    public R<Map<String, Object>> detail(@PathVariable Long id) {
        return R.ok(spuService.detail(id));
    }

    @PutMapping("/{id}")
    public R<Void> update(@PathVariable Long id, @Valid @RequestBody SpuUpdateRequest request) {
        spuService.update(id, request);
        return R.ok();
    }

    @PutMapping("/{id}/status")
    public R<Void> updateStatus(@PathVariable Long id, @Valid @RequestBody SpuStatusRequest request) {
        spuService.updateStatus(id, request.getStatus());
        return R.ok();
    }
}
