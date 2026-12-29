package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 账户间转账（M74，对应表 {@code pms_cash_transfer}）。
 *
 * <p><b>一张单覆盖双边</b>：转出账户减、转入账户增，落库只有一行，不写两条流水。
 * 账户余额的两个派生表分别按 {@link #fromAccountId} / {@link #toAccountId} 聚合，
 * 所以 {@code Σ有效转入 = Σ有效转出}，<b>全店余额合计不因搬钱而变</b>。
 *
 * <p><b>撤销只把 {@link #status} 置为 {@link #VOIDED}</b>：不删行、不写反向流水，
 * 两边余额按 {@code status = 0} 过滤后自动回补（同 M71 付款单、M73 费用单）。
 */
@TableName("pms_cash_transfer")
public class CashTransfer {

    public static final int ACTIVE = 0;
    public static final int VOIDED = 1;

    /** 转账单号前缀：{@code ZZ + yyyyMMdd + 6 位当日序号}。 */
    public static final String NO_PREFIX = "ZZ";

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 转账单号：ZZ+yyyyMMdd+6 位当日序号（撞号现查顺延） */
    private String transferNo;

    /** 转出账户 ID */
    private Long fromAccountId;

    /** 转出账户名称快照（改名不回刷） */
    private String fromAccountName;

    /** 转入账户 ID */
    private Long toAccountId;

    /** 转入账户名称快照（改名不回刷） */
    private String toAccountName;

    /** 转账金额（> 0） */
    private BigDecimal amount;

    /** 转账日期（业务日） */
    private LocalDate transferDate;

    private String handler;

    /** 0 有效 1 已撤销 */
    private Integer status;

    private String voidReason;

    private LocalDateTime voidedAt;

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

    public String getTransferNo() {
        return transferNo;
    }

    public void setTransferNo(String transferNo) {
        this.transferNo = transferNo;
    }

    public Long getFromAccountId() {
        return fromAccountId;
    }

    public void setFromAccountId(Long fromAccountId) {
        this.fromAccountId = fromAccountId;
    }

    public String getFromAccountName() {
        return fromAccountName;
    }

    public void setFromAccountName(String fromAccountName) {
        this.fromAccountName = fromAccountName;
    }

    public Long getToAccountId() {
        return toAccountId;
    }

    public void setToAccountId(Long toAccountId) {
        this.toAccountId = toAccountId;
    }

    public String getToAccountName() {
        return toAccountName;
    }

    public void setToAccountName(String toAccountName) {
        this.toAccountName = toAccountName;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public LocalDate getTransferDate() {
        return transferDate;
    }

    public void setTransferDate(LocalDate transferDate) {
        this.transferDate = transferDate;
    }

    public String getHandler() {
        return handler;
    }

    public void setHandler(String handler) {
        this.handler = handler;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public String getVoidReason() {
        return voidReason;
    }

    public void setVoidReason(String voidReason) {
        this.voidReason = voidReason;
    }

    public LocalDateTime getVoidedAt() {
        return voidedAt;
    }

    public void setVoidedAt(LocalDateTime voidedAt) {
        this.voidedAt = voidedAt;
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
