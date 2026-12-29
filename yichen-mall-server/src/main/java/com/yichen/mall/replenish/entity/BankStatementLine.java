package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 银行对账单逐行（M76，对应表 {@code pms_bank_statement_line}）。
 *
 * <p>一行对一条账内流水（1:1）。勾对锚点是 {@code (matchSource, matchRefId)} + 批次所属账户，
 * 与 {@code AccountFlowRow} 的 {@code source / refId} 同一套编码；
 * <b>同一笔账内流水全局只能被勾一次</b>（跨批次也算，Service 现查拦截）。
 *
 * <p>金额恒为正，方向看 {@link #direction}；{@link #balanceAfter} 是银行给的当日余额，
 * 只用于取批次期末（末行非空值），不参与任何计算。
 */
@TableName("pms_bank_statement_line")
public class BankStatementLine {

    /** 自动勾对 / 手工勾对。 */
    public static final int MATCH_AUTO = 1;
    public static final int MATCH_MANUAL = 2;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long statementId;

    private LocalDate txnDate;

    /** 1 收入 / 2 支出 */
    private Integer direction;

    private BigDecimal amount;

    private BigDecimal balanceAfter;

    private String counterparty;

    private String summary;

    private String bankTxnNo;

    /** 勾到的账内来源 1 回款 / 2 采购付款 / 3 费用 / 4 转账 */
    private Integer matchSource;

    private Long matchRefId;

    private Integer matchType;

    private LocalDateTime matchedAt;

    private String matchedBy;

    private Long tenantId;

    @TableLogic
    private Integer deleted;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getStatementId() {
        return statementId;
    }

    public void setStatementId(Long statementId) {
        this.statementId = statementId;
    }

    public LocalDate getTxnDate() {
        return txnDate;
    }

    public void setTxnDate(LocalDate txnDate) {
        this.txnDate = txnDate;
    }

    public Integer getDirection() {
        return direction;
    }

    public void setDirection(Integer direction) {
        this.direction = direction;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public BigDecimal getBalanceAfter() {
        return balanceAfter;
    }

    public void setBalanceAfter(BigDecimal balanceAfter) {
        this.balanceAfter = balanceAfter;
    }

    public String getCounterparty() {
        return counterparty;
    }

    public void setCounterparty(String counterparty) {
        this.counterparty = counterparty;
    }

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    public String getBankTxnNo() {
        return bankTxnNo;
    }

    public void setBankTxnNo(String bankTxnNo) {
        this.bankTxnNo = bankTxnNo;
    }

    public Integer getMatchSource() {
        return matchSource;
    }

    public void setMatchSource(Integer matchSource) {
        this.matchSource = matchSource;
    }

    public Long getMatchRefId() {
        return matchRefId;
    }

    public void setMatchRefId(Long matchRefId) {
        this.matchRefId = matchRefId;
    }

    public Integer getMatchType() {
        return matchType;
    }

    public void setMatchType(Integer matchType) {
        this.matchType = matchType;
    }

    public LocalDateTime getMatchedAt() {
        return matchedAt;
    }

    public void setMatchedAt(LocalDateTime matchedAt) {
        this.matchedAt = matchedAt;
    }

    public String getMatchedBy() {
        return matchedBy;
    }

    public void setMatchedBy(String matchedBy) {
        this.matchedBy = matchedBy;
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
