package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 管理端拒绝退款的请求体。
 */
@Schema(description = "拒绝退款")
public class RefundRejectRequest {

    @Schema(description = "拒绝理由，会展示给买家", example = "商品已拆封使用，不符合退款条件",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请填写拒绝理由")
    @Size(max = 255, message = "拒绝理由过长")
    private String rejectReason;

    public String getRejectReason() {
        return rejectReason;
    }

    public void setRejectReason(String rejectReason) {
        this.rejectReason = rejectReason;
    }
}
