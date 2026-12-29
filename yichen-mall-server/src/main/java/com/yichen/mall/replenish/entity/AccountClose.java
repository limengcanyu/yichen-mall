package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 资金结账批次（M75，对应表 {@code pms_account_close}）。
 *
 * <p><b>结账 = 冻结历史</b>：一批覆盖一个日期区间（两端都含）与若干账户，
 * 逐账户快照落在 {@link AccountCloseItem}。结账后该账户在该区间内的手工记账一律被拦，
 * 已发生过的事件（订单退款）只体现为「快照 vs 实时」的差异，<b>快照永不回写</b>。
 *
 * <p><b>反结账只置 {@link #status}</b>（1 → 2）并留原因：快照明细不删，
 * 审计要看到「曾经结过、后来为什么重开」。
 */
@TableName("pms_account_close")
public class AccountClose {

    public static final int STATUS_CLOSED = 1;
    public static final int STATUS_REOPENED = 2;

    public static final int SCOPE_SINGLE = 1;
    public static final int SCOPE_ALL = 2;

    /** 结账单号前缀：{@code JS + yyyyMMdd + 6 位当日序号}。 */
    public static final String NO_PREFIX = "JS";

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 结账单号：JS+yyyyMMdd+6 位当日序号（撞号现查顺延） */
    private String closeNo;

    private LocalDate periodFrom;

    private LocalDate periodTo;

    /** 1 指定账户（可多个）/ 2 全部账户 */
    private Integer scope;

    private Integer accountCount;

    /** 1 已结账 / 2 已重开 */
    private Integer status;

    private String createdBy;

    private LocalDateTime createdAt;

    private String reopenedBy;

    private LocalDateTime reopenedAt;

    private String reopenReason;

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

    public String getCloseNo() {
        return closeNo;
    }

    public void setCloseNo(String closeNo) {
        this.closeNo = closeNo;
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

    public Integer getScope() {
        return scope;
    }

    public void setScope(Integer scope) {
        this.scope = scope;
    }

    public Integer getAccountCount() {
        return accountCount;
    }

    public void setAccountCount(Integer accountCount) {
        this.accountCount = accountCount;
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

    public String getReopenedBy() {
        return reopenedBy;
    }

    public void setReopenedBy(String reopenedBy) {
        this.reopenedBy = reopenedBy;
    }

    public LocalDateTime getReopenedAt() {
        return reopenedAt;
    }

    public void setReopenedAt(LocalDateTime reopenedAt) {
        this.reopenedAt = reopenedAt;
    }

    public String getReopenReason() {
        return reopenReason;
    }

    public void setReopenReason(String reopenReason) {
        this.reopenReason = reopenReason;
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
