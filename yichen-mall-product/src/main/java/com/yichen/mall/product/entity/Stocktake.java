package com.yichen.mall.product.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 库存盘点单（M62）。
 *
 * <p>单头只存「范围 + 状态 + 三个计数」：{@code item_count} 生成时写定，
 * {@code counted_count} 保存实盘时刷新；<b>差异行数、盘盈件数、盘亏件数都不落列</b>，
 * 一律按明细 {@code counted_qty - book_qty} 现算（落列就有第二套真相）。
 */
@TableName("pms_stocktake")
public class Stocktake {

    /** 盘点中：明细已生成，可填实盘。 */
    public static final int STATUS_COUNTING = 1;

    /** 待审核：每行都已填实盘，等待确认。 */
    public static final int STATUS_PENDING = 2;

    /** 已完成：已按差异调整库存并写盘点调整流水。 */
    public static final int STATUS_FINISHED = 3;

    /** 已取消：不动库存、不改明细。 */
    public static final int STATUS_CANCELED = 4;

    /** 全量：当前租户全部启用 SKU。 */
    public static final int SCOPE_ALL = 1;

    /** 按分类：该分类及子分类下的启用 SKU。 */
    public static final int SCOPE_CATEGORY = 2;

    /** 手工选：明确点名的 SKU（允许停用，不排除）。 */
    public static final int SCOPE_SKU = 3;

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 盘点单号：PC + yyyyMMdd + 6 位当日序号 */
    private String stocktakeNo;

    /** 盘点名称 */
    private String name;

    /** 盘点范围：1 全量 2 按分类 3 手工选 */
    private Integer scope;

    /** 范围摘要（展示用，不参与计算） */
    private String scopeRef;

    /** 1 盘点中 2 待审核 3 已完成 4 已取消 */
    private Integer status;

    /** 明细行数（生成时写定） */
    private Integer itemCount;

    /** 已填实盘行数（保存实盘时刷新） */
    private Integer countedCount;

    private String createdBy;

    private String submittedBy;

    private String canceledBy;

    /** 生成（开始盘点）时间 */
    private LocalDateTime startedAt;

    /** 提交待审核时间 */
    private LocalDateTime submittedAt;

    /** 确认调整（完成）时间 */
    private LocalDateTime finishedAt;

    private LocalDateTime canceledAt;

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

    public String getStocktakeNo() {
        return stocktakeNo;
    }

    public void setStocktakeNo(String stocktakeNo) {
        this.stocktakeNo = stocktakeNo;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Integer getScope() {
        return scope;
    }

    public void setScope(Integer scope) {
        this.scope = scope;
    }

    public String getScopeRef() {
        return scopeRef;
    }

    public void setScopeRef(String scopeRef) {
        this.scopeRef = scopeRef;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Integer getItemCount() {
        return itemCount;
    }

    public void setItemCount(Integer itemCount) {
        this.itemCount = itemCount;
    }

    public Integer getCountedCount() {
        return countedCount;
    }

    public void setCountedCount(Integer countedCount) {
        this.countedCount = countedCount;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public String getSubmittedBy() {
        return submittedBy;
    }

    public void setSubmittedBy(String submittedBy) {
        this.submittedBy = submittedBy;
    }

    public String getCanceledBy() {
        return canceledBy;
    }

    public void setCanceledBy(String canceledBy) {
        this.canceledBy = canceledBy;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(LocalDateTime startedAt) {
        this.startedAt = startedAt;
    }

    public LocalDateTime getSubmittedAt() {
        return submittedAt;
    }

    public void setSubmittedAt(LocalDateTime submittedAt) {
        this.submittedAt = submittedAt;
    }

    public LocalDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(LocalDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }

    public LocalDateTime getCanceledAt() {
        return canceledAt;
    }

    public void setCanceledAt(LocalDateTime canceledAt) {
        this.canceledAt = canceledAt;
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
