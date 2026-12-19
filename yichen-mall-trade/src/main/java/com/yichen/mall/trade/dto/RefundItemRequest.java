package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 售后明细行：一条订单明细 + 本次退款数量。
 */
@Schema(description = "售后明细行")
public class RefundItemRequest {

    @Schema(description = "订单明细 ID（订单详情里的 items[].id）", example = "11",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请选择订单明细")
    private Long orderItemId;

    @Schema(description = "本次退款数量，不超过该明细可退数量", example = "1",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请填写退款数量")
    @Min(value = 1, message = "退款数量至少 1 件")
    @Max(value = 999, message = "退款数量过大")
    private Integer quantity;

    @Schema(description = "换货目标 SKU（仅换货生效）：须与订单明细同 SPU、已上架、价格相同；"
            + "留空表示原样换同款同规格", example = "21")
    private Long exchangeSkuId;

    public Long getOrderItemId() {
        return orderItemId;
    }

    public void setOrderItemId(Long orderItemId) {
        this.orderItemId = orderItemId;
    }

    public Integer getQuantity() {
        return quantity;
    }

    public void setQuantity(Integer quantity) {
        this.quantity = quantity;
    }

    public Long getExchangeSkuId() {
        return exchangeSkuId;
    }

    public void setExchangeSkuId(Long exchangeSkuId) {
        this.exchangeSkuId = exchangeSkuId;
    }
}
