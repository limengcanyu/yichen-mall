package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 批量发货的只读订单上下文（M46）。
 *
 * <p>由 {@code OrderService.shipContexts} 批量算出，供 CSV 预览判断「这单能不能发」：
 * 状态必须允许发货、且不能是「已发货但只发了一部分」（那需要追加包裹并选明细件数，
 * 仍走单笔弹层）。{@code itemCount} 与 {@code shippedItemCount} 都按明细现算，不落冗余列。
 */
@Schema(description = "批量发货的只读订单上下文")
public class ShipContext {

    @Schema(description = "订单 ID", example = "12")
    private Long id;

    @Schema(description = "订单状态码", example = "1",
            allowableValues = {"0", "1", "2", "3", "4", "5", "6"})
    private Integer status;

    @Schema(description = "订单明细件数合计", example = "3")
    private Integer itemCount;

    @Schema(description = "已发件数合计（按包裹明细现算）", example = "0")
    private Integer shippedItemCount;

    public ShipContext() {
    }

    public ShipContext(Long id, Integer status, Integer itemCount, Integer shippedItemCount) {
        this.id = id;
        this.status = status;
        this.itemCount = itemCount;
        this.shippedItemCount = shippedItemCount;
    }

    /** 剩余未发件数。 */
    public int remainCount() {
        int total = itemCount == null ? 0 : itemCount;
        int shipped = shippedItemCount == null ? 0 : shippedItemCount;
        return Math.max(0, total - shipped);
    }

    public Long getId() {
        return id;
    }

    public Integer getStatus() {
        return status;
    }

    public Integer getItemCount() {
        return itemCount;
    }

    public Integer getShippedItemCount() {
        return shippedItemCount;
    }
}
