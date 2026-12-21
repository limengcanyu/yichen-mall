package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 管理端新增 / 编辑售后原因（M28）。
 */
@Schema(description = "售后原因字典项")
public class RefundReasonRequest {

    @Schema(description = "编码：字母/数字/下划线，2~32 位，保存时统一转大写", example = "QUALITY_ISSUE",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请填写原因编码")
    @Pattern(regexp = "^[A-Za-z0-9_]{2,32}$",
            message = "原因编码只能是 2~32 位字母、数字或下划线（保存时统一转大写）")
    private String code;

    @Schema(description = "名称：买家可见文案，≤50 字", example = "质量问题（破损 / 瑕疵）",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请填写原因名称")
    @Size(max = 50, message = "原因名称不能超过 50 字")
    private String name;

    @Schema(description = "适用范围位掩码：1 仅退款 2 退货退款 4 换货，可相加", example = "6",
            allowableValues = {"1", "2", "3", "4", "5", "6", "7"},
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请选择适用范围")
    @Min(value = 1, message = "适用范围不正确")
    @Max(value = 7, message = "适用范围不正确")
    private Integer typeScope;

    @Schema(description = "排序：0~999，越小越前，默认 999", example = "50")
    @Min(value = 0, message = "排序不能小于 0")
    @Max(value = 999, message = "排序不能大于 999")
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

    public Integer getTypeScope() {
        return typeScope;
    }

    public void setTypeScope(Integer typeScope) {
        this.typeScope = typeScope;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
    }
}
