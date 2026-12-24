package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

/**
 * 批量改价的一行结果（M50）：把「当前价 → 目标价」直接摊在表里，运营不用自己比。
 */
public class PriceImportRow {

    @Schema(description = "CSV 行号（表头是第 1 行）", example = "2")
    private int line;

    @Schema(description = "规格编码", example = "SP000100-1000")
    private String skuNo;

    @Schema(description = "商品编码", example = "SP000100")
    private String spuNo;

    @Schema(description = "规格名称", example = "曜石黑 8GB+256GB")
    private String skuName;

    @Schema(description = "改价前的售价", example = "2199.00")
    private BigDecimal priceBefore;

    @Schema(description = "改价后的售价；无效行为 null", example = "1999.00")
    private BigDecimal priceAfter;

    @Schema(description = "该行是否可执行", example = "true")
    private boolean valid;

    @Schema(description = "不可执行的原因；可执行时为空", example = "价格最多两位小数：19.999")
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

    public BigDecimal getPriceBefore() {
        return priceBefore;
    }

    public void setPriceBefore(BigDecimal priceBefore) {
        this.priceBefore = priceBefore;
    }

    public BigDecimal getPriceAfter() {
        return priceAfter;
    }

    public void setPriceAfter(BigDecimal priceAfter) {
        this.priceAfter = priceAfter;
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
