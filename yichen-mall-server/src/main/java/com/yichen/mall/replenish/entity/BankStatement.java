package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 银行对账单批次（M76，对应表 {@code pms_bank_statement}）。
 *
 * <p><b>对账单只是外部参照物</b>：它保存的是银行给的一份流水拷贝 + 勾对结果，
 * <b>绝不参与余额算式</b>（余额永远是 M73 的六来源现算）。按对账单反写余额是本里程碑的红线。
 *
 * <p>两个余额一内一外：{@link #statementBalance} 是银行期末（导入时取 CSV 末行，可空），
 * 账面期末永远现算（{@code PaymentAccountService.rangeSummary}），所以批次自己不落账面数字。
 *
 * <p>定稿（{@link #STATUS_SETTLED}）是终态：定稿后勾对冻结，可取消定稿回到对账中。
 */
@TableName("pms_bank_statement")
public class BankStatement {

    /** 1 对账中 / 2 已定稿。 */
    public static final int STATUS_OPEN = 1;
    public static final int STATUS_SETTLED = 2;

    /** 1 收入 / 2 支出（与 {@code AccountFlowRow} 的 direction 同一口径）。 */
    public static final int DIRECTION_IN = 1;
    public static final int DIRECTION_OUT = 2;

    /** 批次号前缀：{@code BD + yyyyMMdd + 6 位当日序号}。 */
    public static final String NO_PREFIX = "BD";

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 批次号：BD+yyyyMMdd+6 位当日序号（撞号现查顺延） */
    private String batchNo;

    private Long accountId;

    /** 账户编码快照（改名不改码） */
    private String accountCode;

    /** 账户名称快照（改名不回刷） */
    private String accountName;

    private LocalDate periodFrom;

    private LocalDate periodTo;

    /** 导入行数（一次写定，之后不变；已勾行数不落列，永远现算） */
    private Integer lineCount;

    /** 银行期末余额，取 CSV 末行余额，可空 */
    private BigDecimal statementBalance;

    private Integer status;

    private String createdBy;

    private LocalDateTime createdAt;

    private String settledBy;

    private LocalDateTime settledAt;

    private String remark;

    private Long tenantId;

    @TableLogic
    private Integer deleted;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getBatchNo() {
        return batchNo;
    }

    public void setBatchNo(String batchNo) {
        this.batchNo = batchNo;
    }

    public Long getAccountId() {
        return accountId;
    }

    public void setAccountId(Long accountId) {
        this.accountId = accountId;
    }

    public String getAccountCode() {
        return accountCode;
    }

    public void setAccountCode(String accountCode) {
        this.accountCode = accountCode;
    }

    public String getAccountName() {
        return accountName;
    }

    public void setAccountName(String accountName) {
        this.accountName = accountName;
    }

    public LocalDate getPeriodFrom() {
        return periodFrom;
    }

    public void setPeriodFrom(LocalDate periodFrom) {
        this.periodFrom = periodFrom;
    }

    public LocalDate getPeriodTo() {
        return periodTo;
    }

    public void setPeriodTo(LocalDate periodTo) {
        this.periodTo = periodTo;
    }

    public Integer getLineCount() {
        return lineCount;
    }

    public void setLineCount(Integer lineCount) {
        this.lineCount = lineCount;
    }

    public BigDecimal getStatementBalance() {
        return statementBalance;
    }

    public void setStatementBalance(BigDecimal statementBalance) {
        this.statementBalance = statementBalance;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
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

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }
}
