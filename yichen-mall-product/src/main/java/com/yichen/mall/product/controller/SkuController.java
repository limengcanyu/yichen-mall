package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.product.dto.SkuStockRequest;
import com.yichen.mall.product.service.SkuStockService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * SKU 管理接口。
 */
@RestController
@RequestMapping("/api/admin/skus")
public class SkuController {

    private final SkuStockService skuStockService;

    public SkuController(SkuStockService skuStockService) {
        this.skuStockService = skuStockService;
    }

    @PutMapping("/{id}/stock")
    public R<Map<String, Object>> adjustStock(@PathVariable Long id,
                                              @Valid @RequestBody SkuStockRequest request) {
        return R.ok(skuStockService.adjust(id, request));
    }
}
