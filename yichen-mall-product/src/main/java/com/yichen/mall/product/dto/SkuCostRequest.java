package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

/**
 * 单条设成本价请求（M61）。
 *
 * <p>三态语义：{@code null} 与 {@code 0} 都表示**清空**（未维护），{@code > 0} 表示设置。
 * 与 M57 的 {@code skus[].supplierId} 同法：成本价没有「0 元进货」，0 只是清空的写法。
 */
@Schema(description = "SKU 设成本价请求：null/0 清空（未维护），>0 设置")
public class SkuCostRequest {

    @Schema(description = "采购成本价（元）：null 或 0 清空，>0 设置；最多两位小数、上限 99999999.99；"
            + "超两位小数直接拒绝，不做四舍五入", example = "88.50", nullable = true)
    private BigDecimal costPrice;

    public BigDecimal getCostPrice() {
        return costPrice;
    }

    public void setCostPrice(BigDecimal costPrice) {
        this.costPrice = costPrice;
    }
}
