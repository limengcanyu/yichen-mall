package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 批量发货：单行的执行结果（M46）。
 *
 * <p>三种 {@code result} 的分工与 M45 售后批量完全一致：
 * <ul>
 *   <li>{@code SUCCESS} 已发货（订单转「已发货」，落包裹与明细）；</li>
 *   <li>{@code SKIPPED} 执行前的状态预检没通过（订单已发完、已取消、部分发货等），
 *       本行**没有下发任何 UPDATE**；</li>
 *   <li>{@code FAILED} 真的尝试了但失败（行数据本身有错、订单不存在、并发被抢等），
 *       {@code message} 是原因。</li>
 * </ul>
 */
@Schema(description = "批量发货：单行的执行结果")
public class ShipImportItem {

    public static final String SUCCESS = "SUCCESS";
    public static final String SKIPPED = "SKIPPED";
    public static final String FAILED = "FAILED";

    @Schema(description = "订单号", example = "Y202612231809515127700010")
    private String orderNo;

    @Schema(description = "订单 ID；订单不存在时为 null", example = "12")
    private Long orderId;

    @Schema(description = "执行结果", example = "SUCCESS",
            allowableValues = {"SUCCESS", "SKIPPED", "FAILED"})
    private String result;

    @Schema(description = "执行后的订单状态码（跳过时是当前状态）", example = "2",
            allowableValues = {"0", "1", "2", "3", "4", "5", "6"})
    private Integer statusAfter;

    @Schema(description = "一句话说明：成功时是发货结果，跳过/失败时是原因",
            example = "已发货（3 件）")
    private String message;

    public static ShipImportItem of(String orderNo, Long orderId, String result,
                                    Integer statusAfter, String message) {
        ShipImportItem item = new ShipImportItem();
        item.orderNo = orderNo;
        item.orderId = orderId;
        item.result = result;
        item.statusAfter = statusAfter;
        item.message = message;
        return item;
    }

    public String getOrderNo() {
        return orderNo;
    }

    public Long getOrderId() {
        return orderId;
    }

    public String getResult() {
        return result;
    }

    public Integer getStatusAfter() {
        return statusAfter;
    }

    public String getMessage() {
        return message;
    }
}
