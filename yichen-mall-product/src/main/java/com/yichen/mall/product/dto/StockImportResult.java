package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 库存批量调整的执行结果（M44-3）。
 */
public class StockImportResult {

    @Schema(description = "成功调整的规格数（整批事务，要么全部成功要么为 0）", example = "6")
    private int adjusted;

    @Schema(description = "库存前后变化合计（正数为加库存、负数为减库存）", example = "45")
    private int netChange;

    public int getAdjusted() {
        return adjusted;
    }

    public void setAdjusted(int adjusted) {
        this.adjusted = adjusted;
    }

    public int getNetChange() {
        return netChange;
    }

    public void setNetChange(int netChange) {
        this.netChange = netChange;
    }
}
