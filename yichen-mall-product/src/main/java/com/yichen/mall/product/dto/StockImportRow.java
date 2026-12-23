package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 库存批量调整的一行结果（M44-3）：把「当前 → 目标」直接摊在表里，运营不用自己算。
 */
public class StockImportRow {

    @Schema(description = "CSV 行号（表头是第 1 行）", example = "2")
    private int line;

    @Schema(description = "规格编码", example = "SP000100-1000")
    private String skuNo;

    @Schema(description = "商品编码", example = "SP000100")
    private String spuNo;

    @Schema(description = "规格名称", example = "曜石黑 8GB+256GB")
    private String skuName;

    @Schema(description = "调整方式：SET 覆盖 / DELTA 增减", example = "DELTA", allowableValues = {"SET", "DELTA"})
    private String mode;

    @Schema(description = "调整值（DELTA 可为负）", example = "20")
    private Integer value;

    @Schema(description = "调整前可售库存", example = "120")
    private Integer stockBefore;

    @Schema(description = "调整后可售库存；无效行为 null", example = "140")
    private Integer stockAfter;

    @Schema(description = "该行是否可执行", example = "true")
    private boolean valid;

    @Schema(description = "不可执行的原因；可执行时为空", example = "库存不足：当前 3，按 DELTA -5 会变负数")
    private String message;

    public int getLine() {
        return line;
    }

    public void setLine(int line) {
        this.line = line;
    }

    public String getSkuNo() {
        return skuNo;
    }

    public void setSkuNo(String skuNo) {
        this.skuNo = skuNo;
    }

    public String getSpuNo() {
        return spuNo;
    }

    public void setSpuNo(String spuNo) {
        this.spuNo = spuNo;
    }

    public String getSkuName() {
        return skuName;
    }

    public void setSkuName(String skuName) {
        this.skuName = skuName;
    }

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public Integer getValue() {
        return value;
    }

    public void setValue(Integer value) {
        this.value = value;
    }

    public Integer getStockBefore() {
        return stockBefore;
    }

    public void setStockBefore(Integer stockBefore) {
        this.stockBefore = stockBefore;
    }

    public Integer getStockAfter() {
        return stockAfter;
    }

    public void setStockAfter(Integer stockAfter) {
        this.stockAfter = stockAfter;
    }

    public boolean isValid() {
        return valid;
    }

    public void setValid(boolean valid) {
        this.valid = valid;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }
}
