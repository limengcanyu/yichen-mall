package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 采购退货单（M59）。只因「到货拒收」而生：一批拒收开一张单，退给供应商。
 *
 * <p>状态机只有 {@code 0 待退货 → 1 已退货} 与 {@code 0 → 2 已取消}；已退货不可取消
 * （货已经出门，取消只会把额度放回去）。本表不含任何金额字段——拒收件从未入库，
 * 退货是纯单据流，不动库存、不写流水。
 */
@TableName("pms_purchase_return")
public class PurchaseReturn {

    /** 待退货。 */
    public static final int STATUS_PENDING = 0;

    /** 已退货（已交给供应商）。 */
    public static final int STATUS_FINISHED = 1;

    /** 已取消（额度已释放）。 */
    public static final int STATUS_CANCELED = 2;

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 退货单号：PT+yyyyMMdd+6 位当日序号 */
    private String returnNo;

    /** 来源补货单 ID */
    private Long orderId;

    /** 补货单号（快照） */
    private String replenishNo;

    /** 供应商 ID 快照 */
    private Long supplierId;

    /** 供应商名称快照 */
    private String supplierName;

    /** 0 待退货 1 已退货 2 已取消 */
    private Integer status;

    /** 退货总件数（Σ 明细） */
    private Integer totalQty;

    /** 退货原因 */
    private String reason;

    /** 备注 */
    private String remark;

    /** 建单人 */
    private String createdBy;

    /** 确认已退的操作人 */
    private String finishedBy;

    /** 确认已退时间 */
    private LocalDateTime finishedAt;

    /** 取消人 */
    private String canceledBy;

    /** 取消时间 */
    private LocalDateTime canceledAt;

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

    public String getReturnNo() {
        return returnNo;
    }

    public void setReturnNo(String returnNo) {
        this.returnNo = returnNo;
    }

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    public String getReplenishNo() {
        return replenishNo;
    }

    public void setReplenishNo(String replenishNo) {
        this.replenishNo = replenishNo;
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

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Integer getTotalQty() {
        return totalQty;
    }

    public void setTotalQty(Integer totalQty) {
        this.totalQty = totalQty;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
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

    public String getFinishedBy() {
        return finishedBy;
    }

    public void setFinishedBy(String finishedBy) {
        this.finishedBy = finishedBy;
    }

    public LocalDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(LocalDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }

    public String getCanceledBy() {
        return canceledBy;
    }

    public void setCanceledBy(String canceledBy) {
        this.canceledBy = canceledBy;
    }

    public LocalDateTime getCanceledAt() {
        return canceledAt;
    }

    public void setCanceledAt(LocalDateTime canceledAt) {
        this.canceledAt = canceledAt;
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
