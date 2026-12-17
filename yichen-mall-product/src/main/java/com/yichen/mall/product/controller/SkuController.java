package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.product.dto.SkuStockRequest;
import com.yichen.mall.product.service.SkuStockService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "SKU 库存", description = "后台调整 SKU 可售库存（只动可用库存，不动锁定库存）")
@RestController
@RequestMapping("/api/admin/skus")
public class SkuController {

    private final SkuStockService skuStockService;

    public SkuController(SkuStockService skuStockService) {
        this.skuStockService = skuStockService;
    }

    @Operation(summary = "调整可售库存",
            description = "mode=SET 覆盖为绝对值（≥0）；mode=DELTA 增减（结果不得为负）。"
                    + "每次调整写一条 ADJUST 库存流水，返回调整后的 stock 与 lockedStock")
    @PutMapping("/{id}/stock")
    public R<Map<String, Object>> adjustStock(@Parameter(description = "SKU ID") @PathVariable Long id,
                                              @Valid @RequestBody SkuStockRequest request) {
        return R.ok(skuStockService.adjust(id, request));
    }
}
