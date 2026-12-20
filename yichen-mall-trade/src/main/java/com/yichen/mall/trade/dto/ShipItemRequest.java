package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 本次发货的明细行：某订单明细发多少件。
 *
 * <p>不传明细 = 剩余未发全部（兼容 M19 一次性发完）；
 * 同一请求内重复的 {@code orderItemId} 由服务端合并后校验。
 */
@Schema(name = "ShipItemRequest", description = "发货明细：订单明细 + 本次发出件数")
public class ShipItemRequest {

    @Schema(description = "订单明细 ID（来自订单详情 items[].id）", example = "9",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请选择发货明细")
    private Long orderItemId;

    @Schema(description = "本次发出件数，≥1；累计已发不得超过订单数量", example = "1",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请填写发货件数")
    @Min(value = 1, message = "发货件数至少 1 件")
    private Integer quantity;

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
}
