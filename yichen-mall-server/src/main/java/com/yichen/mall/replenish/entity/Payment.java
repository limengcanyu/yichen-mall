package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 付款单（M71，对应表 {@code pms_payment}）。
 *
 * <p>一张付款单只对一家供应商，冲销明细见 {@link PaymentItem}。撤销只把 {@link #status}
 * 置为 {@link #VOIDED}，<b>不删行、不改明细</b>——已付金额按 {@code status = 0} 过滤后自然回落。
 */
@TableName("pms_payment")
public class Payment {

    public static final int ACTIVE = 0;
    public static final int VOIDED = 1;

    public static final int METHOD_TRANSFER = 1;
    public static final int METHOD_CASH = 2;
    public static final int METHOD_OTHER = 3;

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 付款单号：PM+yyyyMMdd+6 位当日序号 */
    private String paymentNo;

    private Long supplierId;

    /** 供应商名称快照（改名不回刷付款记录） */
    private String supplierName;

    /** 付款时间（业务时间，可回填过去） */
    private LocalDateTime paidAt;

    /** 付款总额 = Σ 冲销明细 */
    private BigDecimal amount;

    /** 1 银行转账 2 现金 3 其它 */
    private Integer method;

    /** 付款账户 ID（M72，可空：空 = 未指定账户，历史单不回填） */
    private Long accountId;

    /** 账户名称快照（M72，改名不回刷） */
    private String accountName;

    /** 使用的预付单 ID（M84，可空） */
    private Long prepaymentId;

    /** 本次用预付冲抵的金额（M84）：现金支出 = amount - prepaidAmount */
    private BigDecimal prepaidAmount;

    private String remark;

    /** 0 有效 1 已撤销 */
    private Integer status;

    private LocalDateTime voidedAt;

    private String voidReason;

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

    public String getPaymentNo() {
        return paymentNo;
    }

    public void setPaymentNo(String paymentNo) {
        this.paymentNo = paymentNo;
    }

    public Long getSupplierId() {
        return supplierId;
    }

    public void setSupplierId(Long supplierId) {
        this.supplierId = supplierId;
    }

    public String getSupplierName() {
        return supplierName;
    }

    public void setSupplierName(String supplierName) {
        this.supplierName = supplierName;
    }

    public LocalDateTime getPaidAt() {
        return paidAt;
    }

    public void setPaidAt(LocalDateTime paidAt) {
        this.paidAt = paidAt;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public Integer getMethod() {
        return method;
    }

    public void setMethod(Integer method) {
        this.method = method;
    }

    public Long getAccountId() {
        return accountId;
    }

    public void setAccountId(Long accountId) {
        this.accountId = accountId;
    }

    public String getAccountName() {
        return accountName;
    }

    public void setAccountName(String accountName) {
        this.accountName = accountName;
    }

    public Long getPrepaymentId() {
        return prepaymentId;
    }

    public void setPrepaymentId(Long prepaymentId) {
        this.prepaymentId = prepaymentId;
    }

    public BigDecimal getPrepaidAmount() {
        return prepaidAmount;
    }

    public void setPrepaidAmount(BigDecimal prepaidAmount) {
        this.prepaidAmount = prepaidAmount;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public LocalDateTime getVoidedAt() {
        return voidedAt;
    }

    public void setVoidedAt(LocalDateTime voidedAt) {
        this.voidedAt = voidedAt;
    }

    public String getVoidReason() {
        return voidReason;
    }

    public void setVoidReason(String voidReason) {
        this.voidReason = voidReason;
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
