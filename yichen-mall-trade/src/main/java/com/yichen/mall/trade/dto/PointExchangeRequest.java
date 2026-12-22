package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 积分兑换配置保存请求（M35，仅管理端）。
 *
 * <p>{@code couponId} 只在新建时有意义；编辑接口忽略该字段（不允许换券，避免已兑换记录口径漂移）。
 * 所需积分上限与 {@code MAX_POINTS} 一致，服务层再兜一层（不只是注解）。
 */
@Schema(description = "积分兑换配置保存请求")
public class PointExchangeRequest {

    @Schema(description = "券模板 ID（新建必填，编辑忽略）", example = "1")
    private Long couponId;

    @Schema(description = "兑换所需积分", example = "500", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请填写所需积分")
    @Min(value = 1, message = "所需积分至少 1 分")
    @Max(value = 100000, message = "所需积分不能超过 100000")
    private Integer points;

    @Schema(description = "排序（越小越优先），缺省 10", example = "10")
    @Min(value = 0, message = "排序不能为负")
    @Max(value = 9999, message = "排序不能超过 9999")
    private Integer sortNo;

    @Schema(description = "是否启用：1 启用 0 停用", example = "1", allowableValues = {"0", "1"})
    private Integer enabled;

    public Long getCouponId() {
        return couponId;
    }

    public void setCouponId(Long couponId) {
        this.couponId = couponId;
    }

    public Integer getPoints() {
        return points;
    }

    public void setPoints(Integer points) {
        this.points = points;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }
}
