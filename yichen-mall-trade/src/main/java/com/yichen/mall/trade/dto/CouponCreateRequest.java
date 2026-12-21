package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 新建优惠券模板（M22）。
 */
@Schema(description = "新建优惠券模板")
public class CouponCreateRequest {

    @Schema(description = "券名称，1–32 字", example = "双十二满减券")
    private String name;

    @Schema(description = "券类型：1 满减 2 折扣", example = "1", allowableValues = {"1", "2"})
    private Integer type;

    @Schema(description = "使用门槛（商品总额），0 表示无门槛", example = "500.00")
    private BigDecimal thresholdAmount;

    @Schema(description = "满减金额，type=1 时必填", example = "50.00")
    private BigDecimal discountAmount;

    @Schema(description = "折扣率，type=2 时必填，0.85 = 85 折", example = "0.85")
    private BigDecimal discountRate;

    @Schema(description = "折扣券最高减免，空表示不封顶", example = "100.00")
    private BigDecimal discountCap;

    @Schema(description = "发放总量，1–100000", example = "1000")
    private Integer totalCount;

    @Schema(description = "有效期开始", example = "2026-12-21T00:00:00")
    private LocalDateTime startTime;

    @Schema(description = "有效期结束（即最晚使用时间）", example = "2027-01-21T23:59:59")
    private LocalDateTime endTime;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Integer getType() {
        return type;
    }

    public void setType(Integer type) {
        this.type = type;
    }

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

    public BigDecimal getDiscountRate() {
        return discountRate;
    }

    public void setDiscountRate(BigDecimal discountRate) {
        this.discountRate = discountRate;
    }

    public BigDecimal getDiscountCap() {
        return discountCap;
    }

    public void setDiscountCap(BigDecimal discountCap) {
        this.discountCap = discountCap;
    }

    public Integer getTotalCount() {
        return totalCount;
    }

    public void setTotalCount(Integer totalCount) {
        this.totalCount = totalCount;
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
}
