package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 满减活动保存请求（M30，仅管理端）。
 *
 * <p>档位整组提交：编辑时先逻辑删旧档位再插入新档位，不提供单档增删接口。
 */
@Schema(description = "满减活动保存请求")
public class PromotionRequest {

    @Schema(description = "活动名称，买家可见（下单会快照进订单）", example = "元旦满减",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请填写活动名称")
    @Size(max = 32, message = "活动名称最多 32 字")
    private String name;

    @Schema(description = "开始时间（含）", example = "2026-12-25 00:00:00",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请选择开始时间")
    private LocalDateTime startTime;

    @Schema(description = "结束时间（不含）", example = "2027-01-03 23:59:59",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请选择结束时间")
    private LocalDateTime endTime;

    @Schema(description = "是否启用：1 启用 0 停用；缺省启用", example = "1", allowableValues = {"0", "1"})
    private Integer enabled;

    @Schema(description = "排序（越小越优先，减免额相同时用它兜底），缺省 10", example = "10")
    private Integer sortNo;

    @Schema(description = "档位列表：1~5 档，门槛不可重复，减免需小于门槛",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请至少配置一个档位")
    @Size(min = 1, max = 5, message = "档位需为 1~5 个")
    private List<@Valid Tier> tiers;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public LocalDateTime getStartTime() {
        return startTime;
    }

    public void setStartTime(LocalDateTime startTime) {
        this.startTime = startTime;
    }

    public LocalDateTime getEndTime() {
        return endTime;
    }

    public void setEndTime(LocalDateTime endTime) {
        this.endTime = endTime;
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

    public List<Tier> getTiers() {
        return tiers;
    }

    public void setTiers(List<Tier> tiers) {
        this.tiers = tiers;
    }

    /** 单个阶梯档位。 */
    @Schema(description = "满减档位")
    public static class Tier {

        @Schema(description = "门槛：商品额满该值命中", example = "200.00",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "请填写档位门槛")
        @DecimalMin(value = "0.01", message = "档位门槛需大于 0")
        @DecimalMax(value = "99999.99", message = "档位门槛不能超过 99999.99 元")
        private BigDecimal thresholdAmount;

        @Schema(description = "减免额（元）：必须小于门槛，避免 0 元单", example = "30.00",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "请填写档位减免额")
        @DecimalMin(value = "0.01", message = "档位减免额需大于 0")
        @DecimalMax(value = "99999.99", message = "档位减免额不能超过 99999.99 元")
        private BigDecimal discountAmount;

        public BigDecimal getThresholdAmount() {
            return thresholdAmount;
        }

        public void setThresholdAmount(BigDecimal thresholdAmount) {
            this.thresholdAmount = thresholdAmount;
        }

        public BigDecimal getDiscountAmount() {
            return discountAmount;
        }

        public void setDiscountAmount(BigDecimal discountAmount) {
            this.discountAmount = discountAmount;
        }
    }
}
