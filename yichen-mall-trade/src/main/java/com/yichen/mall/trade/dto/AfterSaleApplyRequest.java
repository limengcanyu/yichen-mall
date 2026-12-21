package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 买家按明细申请售后的请求体。
 *
 * <p>金额不在请求里：服务端按「订单明细成交单价 × 申请数量」求和，
 * 前端传任何金额都会被忽略，避免「申请退 1 元」或「申请退超额」。
 */
@Schema(description = "按订单明细申请售后")
public class AfterSaleApplyRequest {

    @Schema(description = "售后类型：1 仅退款（不退货） 2 退货退款（已发货/已完成可选） "
            + "3 换货（已发货/已完成可选，金额恒为 0）",
            example = "1", allowableValues = {"1", "2", "3"},
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请选择售后类型")
    @Min(value = 1, message = "售后类型不正确")
    @Max(value = 3, message = "售后类型不正确")
    private Integer type;

    @Schema(description = "售后明细，一行一个订单明细，数量不超过可售后数量",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotEmpty(message = "请选择要售后的商品")
    @Valid
    private List<RefundItemRequest> items;

    @Schema(description = "售后原因字典编码（推荐）：传了则服务端校验存在/启用/适用，"
            + "并用字典当前名称写单据；不传时沿用 reason 自由文本", example = "SIZE_NOT_FIT")
    @Size(max = 32, message = "售后原因编码过长")
    private String reasonCode;

    @Schema(description = "退款原因文本：不传 reasonCode 时必填（历史兼容路径），传了会被字典名称覆盖",
            example = "尺寸不合适")
    @Size(max = 100, message = "退款原因过长")
    private String reason;

    @Schema(description = "补充说明（可空）", example = "只退上衣，裤子留下")
    @Size(max = 500, message = "补充说明过长")
    private String description;

    public Integer getType() {
        return type;
    }

    public void setType(Integer type) {
        this.type = type;
    }

    public List<RefundItemRequest> getItems() {
        return items;
    }

    public void setItems(List<RefundItemRequest> items) {
        this.items = items;
    }

    public String getReasonCode() {
        return reasonCode;
    }

    public void setReasonCode(String reasonCode) {
        this.reasonCode = reasonCode;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }
}
