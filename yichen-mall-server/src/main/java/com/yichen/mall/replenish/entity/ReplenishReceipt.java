package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 补货到货单（M56）。一次登记 = 一条到货单，到货单是过程记录，不删除、不修改。
 */
@TableName("pms_replenish_receipt")
public class ReplenishReceipt {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 到货单号：RR+yyyyMMdd+6 位序号 */
    private String receiptNo;

    /** 所属补货单 ID */
    private Long orderId;

    /** 补货单号（快照，少一次 join） */
    private String replenishNo;

    /** 本次到货件数（Σ 明细） */
    private Integer arrivedQty;

    /**
     * 到货时快照的账期天数（M71）：之后改供应商账期不影响这张单。
     * 为空 = 本列上线前的历史单，或在没有供应商的情况下到货，读时按 30 天算。
     */
    private Integer paymentDays;

    /** 备注 */
    private String remark;

    /** 登记人 */
    private String createdBy;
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

    public String getReceiptNo() {
        return receiptNo;
    }

    public void setReceiptNo(String receiptNo) {
        this.receiptNo = receiptNo;
    }

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    public String getReplenishNo() {
        return replenishNo;
    }

    public void setReplenishNo(String replenishNo) {
        this.replenishNo = replenishNo;
    }

    public Integer getArrivedQty() {
        return arrivedQty;
    }

    public void setArrivedQty(Integer arrivedQty) {
        this.arrivedQty = arrivedQty;
    }

    public Integer getPaymentDays() {
        return paymentDays;
    }

    public void setPaymentDays(Integer paymentDays) {
        this.paymentDays = paymentDays;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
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
