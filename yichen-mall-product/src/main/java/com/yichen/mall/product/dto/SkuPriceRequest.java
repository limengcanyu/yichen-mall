package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/**
 * 单条改价请求（M50）。
 */
@Schema(description = "SKU 改价请求：只改售价，不碰库存、库存锁定与规格集合")
public class SkuPriceRequest {

    @Schema(description = "新售价（元）：大于 0、最多两位小数、上限 99999999.99；超两位小数直接拒绝，不做四舍五入",
            example = "1999.00")
    @NotNull(message = "价格不能为空")
    @DecimalMin(value = "0.01", message = "价格必须大于 0")
    private BigDecimal price;

    public BigDecimal getPrice() {
        return price;
    }

    public void setPrice(BigDecimal price) {
        this.price = price;
    }
}
