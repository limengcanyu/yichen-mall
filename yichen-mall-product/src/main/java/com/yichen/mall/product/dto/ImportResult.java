package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 商品 CSV 导入的执行结果（M44）：各类实际落库条数。
 */
public class ImportResult {

    @Schema(description = "新建商品数", example = "3")
    private int createdSpus;

    @Schema(description = "更新商品数", example = "1")
    private int updatedSpus;

    @Schema(description = "新增规格数", example = "8")
    private int createdSkus;

    @Schema(description = "更新规格数", example = "2")
    private int updatedSkus;

    @Schema(description = "被忽略的库存单元格数（已有 SKU 的库存一律不导入）", example = "2")
    private int skippedStockCells;

    public int getCreatedSpus() {
        return createdSpus;
    }

    public void setCreatedSpus(int createdSpus) {
        this.createdSpus = createdSpus;
    }

    public int getUpdatedSpus() {
        return updatedSpus;
    }

    public void setUpdatedSpus(int updatedSpus) {
        this.updatedSpus = updatedSpus;
    }

    public int getCreatedSkus() {
        return createdSkus;
    }

    public void setCreatedSkus(int createdSkus) {
        this.createdSkus = createdSkus;
    }

    public int getUpdatedSkus() {
        return updatedSkus;
    }

    public void setUpdatedSkus(int updatedSkus) {
        this.updatedSkus = updatedSkus;
    }

    public int getSkippedStockCells() {
        return skippedStockCells;
    }

    public void setSkippedStockCells(int skippedStockCells) {
        this.skippedStockCells = skippedStockCells;
    }
}
