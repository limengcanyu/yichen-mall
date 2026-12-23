package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 批量发货预览的逐行结果（M46）。
 *
 * <p>{@code line} 是 CSV 里的逻辑行号（表头为第 1 行、首个数据行为第 2 行），
 * 与 {@code CsvCodec} 丢弃全空行后的顺序一致；运营对着表格核对时按这个行号找。
 *
 * <p>{@code valid=false} 时 {@code message} 是中文原因；{@code orderId} 与两个件数只有
 * 「订单存在但状态不符」时才有值（订单不存在时为 null），前端据此可以点进订单详情核实。
 */
@Schema(description = "批量发货预览的逐行结果")
public class ShipImportRow {

    @Schema(description = "CSV 逻辑行号（表头为第 1 行）", example = "2")
    private int line;

    @Schema(description = "订单号（trim 后原样）", example = "Y202612231809515127700010")
    private String orderNo;

    @Schema(description = "承运商（通过校验时为归一后的值）", example = "顺丰速运")
    private String company;

    @Schema(description = "运单号（通过校验时为归一后的大写值）", example = "SF1234567890")
    private String trackingNo;

    @Schema(description = "本行是否可发货", example = "true")
    private boolean valid;

    @Schema(description = "不可发货的原因；可发货时为空串", example = "订单当前状态为「已取消」，不可发货")
    private String message;

    @Schema(description = "订单 ID；订单不存在时为 null", example = "12")
    private Long orderId;

    @Schema(description = "订单当前状态码", example = "1",
            allowableValues = {"0", "1", "2", "3", "4", "5", "6"})
    private Integer orderStatus;

    @Schema(description = "订单当前状态中文名", example = "待发货")
    private String statusText;

    @Schema(description = "订单明细件数合计", example = "3")
    private Integer itemCount;

    @Schema(description = "已发件数合计", example = "0")
    private Integer shippedItemCount;

    public int getLine() {
        return line;
    }

    public void setLine(int line) {
        this.line = line;
    }

    public String getOrderNo() {
        return orderNo;
    }

    public void setOrderNo(String orderNo) {
        this.orderNo = orderNo;
    }

    public String getCompany() {
        return company;
    }

    public void setCompany(String company) {
        this.company = company;
    }

    public String getTrackingNo() {
        return trackingNo;
    }

    public void setTrackingNo(String trackingNo) {
        this.trackingNo = trackingNo;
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

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    public Integer getOrderStatus() {
        return orderStatus;
    }

    public void setOrderStatus(Integer orderStatus) {
        this.orderStatus = orderStatus;
    }

    public String getStatusText() {
        return statusText;
    }

    public void setStatusText(String statusText) {
        this.statusText = statusText;
    }

    public Integer getItemCount() {
        return itemCount;
    }

    public void setItemCount(Integer itemCount) {
        this.itemCount = itemCount;
    }

    public Integer getShippedItemCount() {
        return shippedItemCount;
    }

    public void setShippedItemCount(Integer shippedItemCount) {
        this.shippedItemCount = shippedItemCount;
    }
}
