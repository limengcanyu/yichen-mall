package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 费用支出（M73，对应表 {@code pms_expense}）。
 *
 * <p>费用是资金账户的第三条流出腿（另两条是采购付款与退款外的回款）。
 * <b>撤销只把 {@link #status} 置为 {@link #VOIDED}</b>，不删行、不写反向流水——
 * 账户余额按 {@code status = 0} 过滤后自然回加（同 M71 付款单撤销）。
 *
 * <p>科目是内置 7 类枚举：房租 / 水电 / 工资 / 物流 / 办公 / 营销 / 其他，不做可配置字典
 * （设计 §十 第 2 项拍板：等真有报表口径差异再升级）。
 */
@TableName("pms_expense")
public class Expense {

    public static final int ACTIVE = 0;
    public static final int VOIDED = 1;

    public static final int CATEGORY_RENT = 1;
    public static final int CATEGORY_UTILITY = 2;
    public static final int CATEGORY_SALARY = 3;
    public static final int CATEGORY_LOGISTICS = 4;
    public static final int CATEGORY_OFFICE = 5;
    public static final int CATEGORY_MARKETING = 6;
    public static final int CATEGORY_OTHER = 9;

    /** 费用单号前缀：{@code FX + yyyyMMdd + 6 位当日序号}。 */
    public static final String NO_PREFIX = "FX";

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 费用单号：FX+yyyyMMdd+6 位当日序号（撞号现查顺延） */
    private String expenseNo;

    /** 科目：见 CATEGORY_* 常量 */
    private Integer category;

    /** 支出金额（> 0） */
    private BigDecimal amount;

    /** 支出账户 ID */
    private Long accountId;

    /** 账户名称快照（改名不回刷） */
    private String accountName;

    /** 费用发生日期 */
    private LocalDate expenseDate;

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

    public String getExpenseNo() {
        return expenseNo;
    }

    public void setExpenseNo(String expenseNo) {
        this.expenseNo = expenseNo;
    }

    public Integer getCategory() {
        return category;
    }

    public void setCategory(Integer category) {
        this.category = category;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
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

    public LocalDate getExpenseDate() {
        return expenseDate;
    }

    public void setExpenseDate(LocalDate expenseDate) {
        this.expenseDate = expenseDate;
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
