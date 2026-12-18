package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 买家申请整单退款的请求体。
 *
 * <p>金额不在请求里：退款金额恒等于订单实付金额，由服务端取，
 * 前端传任何金额都会被忽略，避免「申请退 1 元」或「申请退超额」。
 */
@Schema(description = "整单退款申请")
public class RefundApplyRequest {

    @Schema(description = "退款原因", example = "不想要了", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请选择退款原因")
    @Size(max = 100, message = "退款原因过长")
    private String reason;

    @Schema(description = "补充说明（可空）", example = "下单时选错了规格")
    @Size(max = 500, message = "补充说明过长")
    private String description;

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
