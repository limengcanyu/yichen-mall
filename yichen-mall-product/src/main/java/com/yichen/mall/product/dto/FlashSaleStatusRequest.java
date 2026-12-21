package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 限时折扣启停请求（M31，仅管理端）：只动开关，不改时间窗与明细。
 */
@Schema(description = "限时折扣启停请求")
public class FlashSaleStatusRequest {

    @Schema(description = "1 启用 0 停用", example = "1", allowableValues = {"0", "1"},
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请选择启停状态")
    @Min(value = 0, message = "启停状态不合法")
    @Max(value = 1, message = "启停状态不合法")
    private Integer enabled;

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }
}
