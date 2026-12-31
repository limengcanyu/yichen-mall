package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 预付冲抵明细（M84，对应表 {@code pms_prepayment_apply}）。
 *
 * <p><b>撤销付款不删本行</b>：撤销只把付款单 {@code status} 置 1，明细按付款单状态看是否生效
 * （与 {@code pms_payment_item} 同一套做法），这样「冲过又撤过」在预付详情里看得见。
 */
@TableName("pms_prepayment_apply")
public class PrepaymentApply {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long prepaymentId;

    private Long paymentId;

    /** 付款单号快照 */
    private String paymentNo;

    /** 本次冲抵额 */
    private BigDecimal amount;

    /** 冲抵时间（= 付款时间） */
    private LocalDateTime appliedAt;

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

    public Long getPrepaymentId() {
        return prepaymentId;
    }

    public void setPrepaymentId(Long prepaymentId) {
        this.prepaymentId = prepaymentId;
    }

    public Long getPaymentId() {
        return paymentId;
    }

    public void setPaymentId(Long paymentId) {
        this.paymentId = paymentId;
    }

    public String getPaymentNo() {
        return paymentNo;
    }

    public void setPaymentNo(String paymentNo) {
        this.paymentNo = paymentNo;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public LocalDateTime getAppliedAt() {
        return appliedAt;
    }

    public void setAppliedAt(LocalDateTime appliedAt) {
        this.appliedAt = appliedAt;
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
