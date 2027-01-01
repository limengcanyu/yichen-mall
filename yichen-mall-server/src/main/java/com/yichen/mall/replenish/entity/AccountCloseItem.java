package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;

/**
 * 资金结账逐账户快照（M75，对应表 {@code pms_account_close_item}）。
 *
 * <p>一行 = 一批 × 一个账户，落「区间首日日初 / 区间内流入流出 / 区间末日日末」+ 五来源分项。
 * <b>没有逐日快照</b>：日记账已结账日仍逐日重算，只有区间末日拿这里的 {@code closingBalance}
 * 做一次「快照 vs 实时」的差异对账（设计 §4.4 的取舍：跨期退款只体现差异，不改历史）。
 */
@TableName("pms_account_close_item")
public class AccountCloseItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long closeId;

    private Long accountId;

    /** 账户名快照：改名不回刷（同 M57/M61/M74） */
    private String accountName;

    private BigDecimal openingBalance;

    private BigDecimal inflow;

    private BigDecimal outflow;

    private BigDecimal closingBalance;

    private BigDecimal paidAmount;

    private BigDecimal receivedAmount;

    private BigDecimal expenseAmount;

    private BigDecimal transferIn;

    private BigDecimal transferOut;

    /** 区间内预付支出（M84）：登记预付那一刻的钱出去 */
    private BigDecimal prepaidAmount;

    /** 区间内预付退回（M85，流入方向；不落快照汇总数，只做来源审计）。 */
    private BigDecimal prepaidRefundAmount;

    private Integer dayCount;

    private Long tenantId;

    @TableLogic
    private Integer deleted;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getCloseId() {
        return closeId;
    }

    public void setCloseId(Long closeId) {
        this.closeId = closeId;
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

    public BigDecimal getOpeningBalance() {
        return openingBalance;
    }

    public void setOpeningBalance(BigDecimal openingBalance) {
        this.openingBalance = openingBalance;
    }

    public BigDecimal getInflow() {
        return inflow;
    }

    public void setInflow(BigDecimal inflow) {
        this.inflow = inflow;
    }

    public BigDecimal getOutflow() {
        return outflow;
    }

    public void setOutflow(BigDecimal outflow) {
        this.outflow = outflow;
    }

    public BigDecimal getClosingBalance() {
        return closingBalance;
    }

    public void setClosingBalance(BigDecimal closingBalance) {
        this.closingBalance = closingBalance;
    }

    public BigDecimal getPaidAmount() {
        return paidAmount;
    }

    public void setPaidAmount(BigDecimal paidAmount) {
        this.paidAmount = paidAmount;
    }

    public BigDecimal getReceivedAmount() {
        return receivedAmount;
    }

    public void setReceivedAmount(BigDecimal receivedAmount) {
        this.receivedAmount = receivedAmount;
    }

    public BigDecimal getExpenseAmount() {
        return expenseAmount;
    }

    public void setExpenseAmount(BigDecimal expenseAmount) {
        this.expenseAmount = expenseAmount;
    }

    public BigDecimal getTransferIn() {
        return transferIn;
    }

    public void setTransferIn(BigDecimal transferIn) {
        this.transferIn = transferIn;
    }

    public BigDecimal getTransferOut() {
        return transferOut;
    }

    public void setTransferOut(BigDecimal transferOut) {
        this.transferOut = transferOut;
    }

    public BigDecimal getPrepaidAmount() {
        return prepaidAmount;
    }

    public void setPrepaidAmount(BigDecimal prepaidAmount) {
        this.prepaidAmount = prepaidAmount;
    }

    public BigDecimal getPrepaidRefundAmount() {
        return prepaidRefundAmount;
    }

    public void setPrepaidRefundAmount(BigDecimal prepaidRefundAmount) {
        this.prepaidRefundAmount = prepaidRefundAmount;
    }

    public Integer getDayCount() {
        return dayCount;
    }

    public void setDayCount(Integer dayCount) {
        this.dayCount = dayCount;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }
}
