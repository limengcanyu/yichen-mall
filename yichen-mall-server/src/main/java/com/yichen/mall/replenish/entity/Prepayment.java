package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 供应商预付单（M84，对应表 {@code pms_prepayment}）。
 *
 * <p>预付是<b>资产</b>：登记那一刻钱已经从账户出去了，之后到货才变成应付、付款时用预付余额冲抵。
 * 冲抵明细见 {@link PrepaymentApply}。
 *
 * <p>{@link #usedAmount} 是计数列（并发冲抵靠条件 UPDATE 守额度），
 * 余额 {@code amount − usedAmount} <b>现算不落列</b>，见 {@code PrepaymentRow.balance()}。
 */
@TableName("pms_prepayment")
public class Prepayment {

    /** 有效：还有余额（或刚用完但状态没来得及翻，余额由 used_amount 现算判定）。 */
    public static final int ACTIVE = 1;

    /** 已用完：used_amount 追平 amount。 */
    public static final int USED_UP = 2;

    /** 已作废：仅从未被冲抵过、也从未退回过的预付单可以作废（等于把这笔预付抹掉）。 */
    public static final int VOIDED = 3;

    /** 已退回：{@code refunded_amount} 追平 {@code amount}（钱全回来了，M85）。 */
    public static final int REFUNDED = 4;

    public static final int METHOD_TRANSFER = 1;
    public static final int METHOD_CASH = 2;
    public static final int METHOD_OTHER = 3;

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 预付单号：PP+yyyyMMdd+6 位当日序号 */
    private String prepayNo;

    private Long supplierId;

    /** 供应商名称快照（改名不回刷） */
    private String supplierName;

    /** 预付总额 */
    private BigDecimal amount;

    /** 已被冲抵的合计 */
    private BigDecimal usedAmount;

    /** 已退回合计（M85，条件 UPDATE 自增；与 usedAmount 一起守 {@code used + refunded <= amount}） */
    private BigDecimal refundedAmount;

    /** 付款业务日期（不晚于登记当天） */
    private LocalDate payDate;

    /** 资金账户 ID（可空 = 未归户，不计入任何账户余额） */
    private Long accountId;

    /** 账户名称快照 */
    private String accountName;

    /** 1 银行转账 2 现金 3 其它 */
    private Integer method;

    /** 1 有效 2 已用完 3 已作废 4 已退回 */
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

    public BigDecimal getUsedAmount() {
        return usedAmount;
    }

    public void setUsedAmount(BigDecimal usedAmount) {
        this.usedAmount = usedAmount;
    }

    public BigDecimal getRefundedAmount() {
        return refundedAmount;
    }

    public void setRefundedAmount(BigDecimal refundedAmount) {
        this.refundedAmount = refundedAmount;
    }

    public LocalDate getPayDate() {
        return payDate;
    }

    public void setPayDate(LocalDate payDate) {
        this.payDate = payDate;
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
