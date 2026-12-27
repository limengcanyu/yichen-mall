package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 补货单（M55 / M56）。本身只记录采购意向，不改任何库存；到货登记（M56）才写库存。
 */
@TableName("pms_replenish_order")
public class ReplenishOrder {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 补货单号：RP+yyyyMMdd+6 位序号 */
    private String replenishNo;

    /** 供应商 ID（M57，可空：未指定供应商的单） */
    private Long supplierId;

    /** 供应商名称快照（M57，生成当时的名称，改名不回刷） */
    private String supplierName;

    /** 明细行数（快照） */
    private Integer itemCount;

    /** 建议补货总量（快照） */
    private Integer totalQty;

    /** 建议采购金额快照（M61，Σ 行金额；有明细缺成本价时为 NULL） */
    private java.math.BigDecimal totalAmount;

    /** 0 待下单 1 已下单 2 已取消 3 部分到货 4 已到货 */
    private Integer status;

    /** 累计已到件数（M56，= Σ 明细 arrivedQty），含拒收件数 */
    private Integer arrivedQty;

    /** 累计入库件数（M58，= Σ 明细 receivedQty） */
    private Integer receivedQty;

    /** 累计拒收件数（M58，= Σ 明细 rejectedQty） */
    private Integer rejectedQty;

    /** 首次「全部到齐」的时间，部分到货时为空 */
    private LocalDateTime receivedAt;

    /** 生成时使用的销售窗口（快照） */
    private Integer salesDays;

    /** 生成人 */
    private String createdBy;

    /** 标记已下单的人 */
    private String orderedBy;

    /** 标记已下单的时间 */
    private LocalDateTime orderedAt;

    /** 承诺到货日（M69，可空：空=未约定交期，不参与准时率；落库后不可改） */
    private LocalDate expectedDate;

    /** 备注 */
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

    public Integer getItemCount() {
        return itemCount;
    }

    public void setItemCount(Integer itemCount) {
        this.itemCount = itemCount;
    }

    public Integer getTotalQty() {
        return totalQty;
    }

    public void setTotalQty(Integer totalQty) {
        this.totalQty = totalQty;
    }

    public java.math.BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public void setTotalAmount(java.math.BigDecimal totalAmount) {
        this.totalAmount = totalAmount;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Integer getArrivedQty() {
        return arrivedQty;
    }

    public void setArrivedQty(Integer arrivedQty) {
        this.arrivedQty = arrivedQty;
    }

    public Integer getReceivedQty() {
        return receivedQty;
    }

    public void setReceivedQty(Integer receivedQty) {
        this.receivedQty = receivedQty;
    }

    public Integer getRejectedQty() {
        return rejectedQty;
    }

    public void setRejectedQty(Integer rejectedQty) {
        this.rejectedQty = rejectedQty;
    }

    public LocalDateTime getReceivedAt() {
        return receivedAt;
    }

    public void setReceivedAt(LocalDateTime receivedAt) {
        this.receivedAt = receivedAt;
    }

    public Integer getSalesDays() {
        return salesDays;
    }

    public void setSalesDays(Integer salesDays) {
        this.salesDays = salesDays;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public String getOrderedBy() {
        return orderedBy;
    }

    public void setOrderedBy(String orderedBy) {
        this.orderedBy = orderedBy;
    }

    public LocalDateTime getOrderedAt() {
        return orderedAt;
    }

    public void setOrderedAt(LocalDateTime orderedAt) {
        this.orderedAt = orderedAt;
    }

    public LocalDate getExpectedDate() {
        return expectedDate;
    }

    public void setExpectedDate(LocalDate expectedDate) {
        this.expectedDate = expectedDate;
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
