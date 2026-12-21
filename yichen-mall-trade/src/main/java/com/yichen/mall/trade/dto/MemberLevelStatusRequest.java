package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 会员等级启停请求（M32，仅管理端）：只动开关，不改门槛与倍率。
 */
@Schema(description = "会员等级启停请求")
public class MemberLevelStatusRequest {

    @Schema(description = "1 启用 0 停用（至少保留一档启用）", example = "1", allowableValues = {"0", "1"},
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
