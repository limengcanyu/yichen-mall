package com.yichen.mall.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 店铺续期请求（M42）。
 *
 * <p>续期在原到期时间（已过期则从现在）上顺延；{@code enable} 只是「顺手启用」的开关，
 * 默认 false——被到期任务停用的店铺要不要恢复经营，由人决定。
 */
@Schema(description = "店铺续期请求")
public class TenantRenewRequest {

    @Schema(description = "续期天数，1~3650", example = "90", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请填写续期天数")
    @Min(value = 1, message = "续期天数需在 1~3650 天之间")
    @Max(value = 3650, message = "续期天数需在 1~3650 天之间")
    private Integer days;

    @Schema(description = "是否同时启用店铺（默认 false，仅延长到期时间）", example = "false")
    private Boolean enable;

    public Integer getDays() {
        return days;
    }

    public void setDays(Integer days) {
        this.days = days;
    }

    public Boolean getEnable() {
        return enable;
    }

    public void setEnable(Boolean enable) {
        this.enable = enable;
    }
}
