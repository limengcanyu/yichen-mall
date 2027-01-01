package com.yichen.mall.framework.job.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 定时任务「最近一次执行状态」（M88），每个任务一行，永不逻辑删除。
 *
 * <p>{@code total_runs} / {@code failed_runs} 含空跑成功，是执行成功率的唯一来源；
 * 流水表 {@code sys_job_run} 只记有事的那几次，不能用它算成功率。
 */
@TableName("sys_job_state")
public class JobState {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 任务编码，见 {@code JobCodes}。 */
    private String taskCode;

    /** 任务中文名快照（改名不回刷）。 */
    private String taskName;

    /** 最近一次触发：1 定时 2 手动。 */
    private Integer lastTriggerType;

    /** 最近一次结果：2 成功 3 失败。 */
    private Integer lastStatus;

    private LocalDateTime lastStartedAt;

    private LocalDateTime lastFinishedAt;

    private Integer lastDurationMs;

    private Integer lastTenantCount;

    private Integer lastAffectedCount;

    private String lastDetail;

    /** 最近一次失败原因，成功后清空。 */
    private String lastError;

    /** 累计运行次数（含空跑成功）。 */
    private Long totalRuns;

    /** 累计失败次数。 */
    private Long failedRuns;

    /** 连续失败次数，成功后归零。 */
    private Integer consecutiveFailures;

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

    public String getTaskCode() {
        return taskCode;
    }

    public void setTaskCode(String taskCode) {
        this.taskCode = taskCode;
    }

    public String getTaskName() {
        return taskName;
    }

    public void setTaskName(String taskName) {
        this.taskName = taskName;
    }

    public Integer getLastTriggerType() {
        return lastTriggerType;
    }

    public void setLastTriggerType(Integer lastTriggerType) {
        this.lastTriggerType = lastTriggerType;
    }

    public Integer getLastStatus() {
        return lastStatus;
    }

    public void setLastStatus(Integer lastStatus) {
        this.lastStatus = lastStatus;
    }

    public LocalDateTime getLastStartedAt() {
        return lastStartedAt;
    }

    public void setLastStartedAt(LocalDateTime lastStartedAt) {
        this.lastStartedAt = lastStartedAt;
    }

    public LocalDateTime getLastFinishedAt() {
        return lastFinishedAt;
    }

    public void setLastFinishedAt(LocalDateTime lastFinishedAt) {
        this.lastFinishedAt = lastFinishedAt;
    }

    public Integer getLastDurationMs() {
        return lastDurationMs;
    }

    public void setLastDurationMs(Integer lastDurationMs) {
        this.lastDurationMs = lastDurationMs;
    }

    public Integer getLastTenantCount() {
        return lastTenantCount;
    }

    public void setLastTenantCount(Integer lastTenantCount) {
        this.lastTenantCount = lastTenantCount;
    }

    public Integer getLastAffectedCount() {
        return lastAffectedCount;
    }

    public void setLastAffectedCount(Integer lastAffectedCount) {
        this.lastAffectedCount = lastAffectedCount;
    }

    public String getLastDetail() {
        return lastDetail;
    }

    public void setLastDetail(String lastDetail) {
        this.lastDetail = lastDetail;
    }

    public String getLastError() {
        return lastError;
    }

    public void setLastError(String lastError) {
        this.lastError = lastError;
    }

    public Long getTotalRuns() {
        return totalRuns;
    }

    public void setTotalRuns(Long totalRuns) {
        this.totalRuns = totalRuns;
    }

    public Long getFailedRuns() {
        return failedRuns;
    }

    public void setFailedRuns(Long failedRuns) {
        this.failedRuns = failedRuns;
    }

    public Integer getConsecutiveFailures() {
        return consecutiveFailures;
    }

    public void setConsecutiveFailures(Integer consecutiveFailures) {
        this.consecutiveFailures = consecutiveFailures;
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
