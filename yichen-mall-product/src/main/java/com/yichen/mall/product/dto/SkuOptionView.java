package com.yichen.mall.product.dto;

import com.yichen.mall.product.entity.Sku;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 管理端 SKU 选项（M62 盘点「手工选 SKU」的远程搜索行）。
 *
 * <p>只给选货需要的字段：编码、名称、所属商品、当前库存与状态；
 * 不复用商品详情视图（那里带相册、属性、成本价，一次搜 20 条太重）。
 */
public record SkuOptionView(
        @Schema(description = "SKU ID", example = "1000") Long id,
        @Schema(description = "SKU 编码", example = "SP000100-1000") String skuNo,
        @Schema(description = "SKU 名称", example = "曜石黑 8GB+256GB") String skuName,
        @Schema(description = "商品名称", example = "星辰 X5 Pro 5G 手机") String spuName,
        @Schema(description = "当前可用库存", example = "120") Integer stock,
        @Schema(description = "锁定库存", example = "3") Integer lockedStock,
        @Schema(description = "1 在售 0 停用", example = "1") Integer status) {

    public static SkuOptionView of(Sku sku, String spuName) {
        return new SkuOptionView(sku.getId(), sku.getSkuNo(), sku.getName(), spuName,
                sku.getStock() == null ? 0 : sku.getStock(),
                sku.getLockedStock() == null ? 0 : sku.getLockedStock(),
                sku.getStatus());
    }
}
