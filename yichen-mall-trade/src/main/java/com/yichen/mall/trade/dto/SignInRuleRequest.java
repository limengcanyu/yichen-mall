package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 签到规则保存请求（M34，仅管理端）。
 *
 * <p>单店主数据，一次保存就是「生效规则」：没有记录时新建，有记录时覆盖更新。
 * {@code basePoints} 与 {@code cycleBonus} 不能同时为 0（否则等于不发），由服务层兜底报错。
 */
@Schema(description = "签到规则保存请求")
public class SignInRuleRequest {

    @Schema(description = "规则名称，仅后台可见", example = "每日签到", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请填写规则名称")
    @Size(max = 32, message = "规则名称最多 32 字")
    private String name;

    @Schema(description = "每日基础积分", example = "5", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请填写每日基础积分")
    @Min(value = 0, message = "每日基础积分不能为负")
    @Max(value = 10000, message = "每日基础积分不能超过 10000")
    private Integer basePoints;

    @Schema(description = "连签周期（天）：满周期当天额外奖励", example = "7", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请填写连签周期")
    @Min(value = 1, message = "连签周期至少 1 天")
    @Max(value = 30, message = "连签周期不能超过 30 天")
    private Integer cycleDays;

    @Schema(description = "满一个周期的额外积分", example = "20", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请填写周期额外积分")
    @Min(value = 0, message = "周期额外积分不能为负")
    @Max(value = 10000, message = "周期额外积分不能超过 10000")
    private Integer cycleBonus;

    @Schema(description = "是否启用：1 启用 0 停用；停用后不能签到", example = "1", allowableValues = {"0", "1"})
    private Integer enabled;

    @Schema(description = "排序（越小越优先），缺省 10", example = "10")
    @Min(value = 0, message = "排序不能为负")
    @Max(value = 9999, message = "排序不能超过 9999")
    private Integer sortNo;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Integer getBasePoints() {
        return basePoints;
    }

    public void setBasePoints(Integer basePoints) {
        this.basePoints = basePoints;
    }

    public Integer getCycleDays() {
        return cycleDays;
    }

    public void setCycleDays(Integer cycleDays) {
        this.cycleDays = cycleDays;
    }

    public Integer getCycleBonus() {
        return cycleBonus;
    }

    public void setCycleBonus(Integer cycleBonus) {
        this.cycleBonus = cycleBonus;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
    }
}
