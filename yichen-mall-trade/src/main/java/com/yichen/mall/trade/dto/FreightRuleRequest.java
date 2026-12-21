package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * 运费规则保存请求（M29，仅管理端）。
 *
 * <p>单店主数据，一次保存就是「生效规则」：没有记录时新建，有记录时覆盖更新。
 */
@Schema(description = "运费规则保存请求")
public class FreightRuleRequest {

    @Schema(description = "规则名称，仅后台可见", example = "默认运费", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请填写规则名称")
    @Size(max = 32, message = "规则名称最多 32 字")
    private String name;

    @Schema(description = "满额包邮门槛（元）：商品额达到该值免运费；0 表示永久包邮",
            example = "99.00", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请填写包邮门槛")
    @DecimalMin(value = "0", message = "包邮门槛不能为负")
    @DecimalMax(value = "99999", message = "包邮门槛不能超过 99999 元")
    private BigDecimal freeThreshold;

    @Schema(description = "未达门槛时收取的运费（元）：0 表示免运费", example = "8.00",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请填写基础运费")
    @DecimalMin(value = "0", message = "基础运费不能为负")
    @DecimalMax(value = "999.99", message = "基础运费不能超过 999.99 元")
    private BigDecimal baseFee;

    @Schema(description = "是否启用：1 启用 0 停用；停用后全店免运费", example = "1",
            allowableValues = {"0", "1"})
    private Integer enabled;

    @Schema(description = "排序（越小越优先），缺省 10", example = "10")
    private Integer sortNo;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public BigDecimal getFreeThreshold() {
        return freeThreshold;
    }

    public void setFreeThreshold(BigDecimal freeThreshold) {
        this.freeThreshold = freeThreshold;
    }

    public BigDecimal getBaseFee() {
        return baseFee;
    }

    public void setBaseFee(BigDecimal baseFee) {
        this.baseFee = baseFee;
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
