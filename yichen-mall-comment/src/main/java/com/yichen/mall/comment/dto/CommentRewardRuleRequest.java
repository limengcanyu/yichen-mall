package com.yichen.mall.comment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 评价奖励规则保存请求（M33，仅管理端）。
 *
 * <p>单店主数据，一次保存就是「生效规则」：没有记录时新建，有记录时覆盖更新。
 * 两项奖励不能同时为 0（否则等于不发），由服务层兜底报错。
 */
@Schema(description = "评价奖励规则保存请求")
public class CommentRewardRuleRequest {

    @Schema(description = "规则名称，仅后台可见", example = "评价有礼", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请填写规则名称")
    @Size(max = 32, message = "规则名称最多 32 字")
    private String name;

    @Schema(description = "文字评价奖励积分（无图也发）", example = "10", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请填写文字评价奖励")
    @Min(value = 0, message = "文字评价奖励不能为负")
    @Max(value = 10000, message = "文字评价奖励不能超过 10000 积分")
    private Integer basePoints;

    @Schema(description = "带图额外奖励积分（与文字奖励相加）", example = "20",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请填写带图奖励")
    @Min(value = 0, message = "带图奖励不能为负")
    @Max(value = 10000, message = "带图奖励不能超过 10000 积分")
    private Integer imagePoints;

    @Schema(description = "是否启用：1 启用 0 停用；停用后不再发放评价奖励", example = "1",
            allowableValues = {"0", "1"})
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

    public Integer getImagePoints() {
        return imagePoints;
    }

    public void setImagePoints(Integer imagePoints) {
        this.imagePoints = imagePoints;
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
