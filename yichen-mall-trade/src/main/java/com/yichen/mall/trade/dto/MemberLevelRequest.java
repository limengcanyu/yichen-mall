package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * 会员等级保存请求（M32）：编码保存转大写，成长值门槛不可重复。
 */
@Schema(description = "会员等级保存请求")
public class MemberLevelRequest {

    @Schema(description = "等级编码：字母/数字/下划线，保存转大写", example = "SILVER",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @Pattern(regexp = "^[A-Za-z0-9_]{1,32}$", message = "等级编码只能包含字母、数字与下划线，最多 32 位")
    private String code;

    @Schema(description = "等级名称", example = "银卡会员", requiredMode = Schema.RequiredMode.REQUIRED)
    @Size(max = 32, message = "等级名称最多 32 字")
    private String name;

    @Schema(description = "达到该等级所需的最小成长值（不可为负，不可与其它档位重复）", example = "1000")
    private Long growthMin;

    @Schema(description = "积分倍率：1 元实付获得多少积分，(0, 10]", example = "1.2")
    private BigDecimal pointRate;

    @Schema(description = "排序，越小越靠前", example = "20")
    private Integer sortNo;

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Long getGrowthMin() {
        return growthMin;
    }

    public void setGrowthMin(Long growthMin) {
        this.growthMin = growthMin;
    }

    public BigDecimal getPointRate() {
        return pointRate;
    }

    public void setPointRate(BigDecimal pointRate) {
        this.pointRate = pointRate;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
    }
}
