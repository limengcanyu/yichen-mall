package com.yichen.mall.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 店铺结算单（对应表 mkt_settlement，M51）。
 *
 * <p>一张单 = 一个闭开区间 + 一个佣金率快照，金额生成后不再变：只能「确认」或「作废」。
 * 口径与运营看板同源（{@code gmv} 按 {@code pay_time} 归集、{@code refund_amount} 按退款完成时间归集），
 * 所以「看板某月净 GMV」与「该月结算单 {@code net_gmv}」必然相等。
 */
@TableName("mkt_settlement")
public class Settlement {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 结算单号：ST + yyyyMMdd + 6 位序号（同租户内唯一，由 Service 现查保证） */
    private String settleNo;

    /** 结算区间开始（含） */
    private LocalDate periodStart;

    /** 结算区间结束（不含，存最后一天的次日，与 DashboardRange 一致） */
    private LocalDate periodEnd;

    /** 区间内已付款订单数（快照） */
    private Integer orderCount;

    /** 区间内实付金额之和（按 pay_time 归集，含之后退款的单） */
    private BigDecimal gmv;

    /** 区间内已完成退款单数（快照） */
    private Integer refundCount;

    /** 区间内已退款金额之和（按 refund_time 归集） */
    private BigDecimal refundAmount;

    /** 净 GMV = max(gmv - refundAmount, 0) */
    private BigDecimal netGmv;

    /** 佣金率快照（生成时读配置，改配置只影响之后的单） */
    private BigDecimal commissionRate;

    /** 佣金 = netGmv × commissionRate */
    private BigDecimal commissionAmount;

    /** 应结金额 = netGmv - commissionAmount */
    private BigDecimal settleAmount;

    /** 0 待确认 1 已确认 2 已作废 */
    private Integer status;

    /** 确认人或作废操作人 */
    private String settledBy;

    /** 确认或作废时间 */
    private LocalDateTime settledAt;

    /** 备注 */
    private String remark;

    private Long tenantId;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @TableLogic
    private Integer deleted;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getSettleNo() {
        return settleNo;
    }

    public void setSettleNo(String settleNo) {
        this.settleNo = settleNo;
    }

    public LocalDate getPeriodStart() {
        return periodStart;
    }

    public void setPeriodStart(LocalDate periodStart) {
        this.periodStart = periodStart;
    }

    public LocalDate getPeriodEnd() {
        return periodEnd;
    }

    public void setPeriodEnd(LocalDate periodEnd) {
        this.periodEnd = periodEnd;
    }

    public Integer getOrderCount() {
        return orderCount;
    }

    public void setOrderCount(Integer orderCount) {
        this.orderCount = orderCount;
    }

    public BigDecimal getGmv() {
        return gmv;
    }

    public void setGmv(BigDecimal gmv) {
        this.gmv = gmv;
    }

    public Integer getRefundCount() {
        return refundCount;
    }

    public void setRefundCount(Integer refundCount) {
        this.refundCount = refundCount;
    }

    public BigDecimal getRefundAmount() {
        return refundAmount;
    }

    public void setRefundAmount(BigDecimal refundAmount) {
        this.refundAmount = refundAmount;
    }

    public BigDecimal getNetGmv() {
        return netGmv;
    }

    public void setNetGmv(BigDecimal netGmv) {
        this.netGmv = netGmv;
    }

    public BigDecimal getCommissionRate() {
        return commissionRate;
    }

    public void setCommissionRate(BigDecimal commissionRate) {
        this.commissionRate = commissionRate;
    }

    public BigDecimal getCommissionAmount() {
        return commissionAmount;
    }

    public void setCommissionAmount(BigDecimal commissionAmount) {
        this.commissionAmount = commissionAmount;
    }

    public BigDecimal getSettleAmount() {
        return settleAmount;
    }

    public void setSettleAmount(BigDecimal settleAmount) {
        this.settleAmount = settleAmount;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public String getSettledBy() {
        return settledBy;
    }

    public void setSettledBy(String settledBy) {
        this.settledBy = settledBy;
    }

    public LocalDateTime getSettledAt() {
        return settledAt;
    }

    public void setSettledAt(LocalDateTime settledAt) {
        this.settledAt = settledAt;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }
}
