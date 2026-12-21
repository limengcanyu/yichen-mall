package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 管理端启停售后原因（M28）。
 */
@Schema(description = "售后原因启停")
public class RefundReasonStatusRequest {

    @Schema(description = "1 启用 0 停用", example = "0", allowableValues = {"0", "1"},
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请选择状态")
    @Min(value = 0, message = "状态不正确")
    @Max(value = 1, message = "状态不正确")
    private Integer enabled;

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }
}
