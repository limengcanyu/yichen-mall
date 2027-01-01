package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 预付退回单（M85，对应表 {@code pms_prepayment_refund}）。
 *
 * <p>一条退回单 = 一次<b>真实的钱回流</b>：供应商把没用完的预付款退回来，账户余额加回
 * （余额第八来源），预付单的 {@code refunded_amount} 累加。
 *
 * <p>与 M84 的「作废」区别：作废 = 这笔预付从未真实发生（登记错了），退回 = 真实发生后又退回来。
 * 退回不碰 {@code used_amount}、不碰付款单，所以<b>已冲抵过付款的预付单照样能退剩下的钱</b>。
 *
 * <p>状态只有 0 有效 / 1 已撤销：撤销只置状态（条件 UPDATE），账户余额与预付单额度自然回落，
 * 不写反向流水、不做负数红冲（与付款、费用、转账同一套撤销口径）。
 */
@TableName("pms_prepayment_refund")
public class PrepaymentRefund {

    /** 有效。 */
    public static final int ACTIVE = 0;

    /** 已撤销（只置状态，行保留）。 */
    public static final int VOIDED = 1;

    public static final int METHOD_TRANSFER = 1;
    public static final int METHOD_CASH = 2;
    public static final int METHOD_OTHER = 3;

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 退回单号：PR+yyyyMMdd+6 位当日序号 */
    private String refundNo;

    private Long prepaymentId;

    /** 预付单号快照 */
    private String prepayNo;

    private Long supplierId;

    /** 供应商名称快照（改名不回刷） */
    private String supplierName;

    /** 本次退回金额 */
    private BigDecimal amount;

    /** 退回业务日期（不晚于今天、不早于预付日期） */
    private LocalDate refundDate;

    /** 退回入账的资金账户 ID（可空 = 未归户） */
    private Long accountId;

    /** 账户名称快照 */
    private String accountName;

    /** 1 银行转账 2 现金 3 其它 */
    private Integer method;

    /** 0 有效 1 已撤销 */
    private Integer status;

    private LocalDateTime voidedAt;

    private String voidReason;

    private String remark;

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

    public String getRefundNo() {
        return refundNo;
    }

    public void setRefundNo(String refundNo) {
        this.refundNo = refundNo;
    }

    public Long getPrepaymentId() {
        return prepaymentId;
    }

    public void setPrepaymentId(Long prepaymentId) {
        this.prepaymentId = prepaymentId;
    }

    public String getPrepayNo() {
        return prepayNo;
    }

    public void setPrepayNo(String prepayNo) {
        this.prepayNo = prepayNo;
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

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public LocalDate getRefundDate() {
        return refundDate;
    }

    public void setRefundDate(LocalDate refundDate) {
        this.refundDate = refundDate;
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

    public Integer getMethod() {
        return method;
    }

    public void setMethod(Integer method) {
        this.method = method;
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
