package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 采购红字发票（M82，对应表 {@code pms_purchase_invoice_red}）。
 *
 * <p>进项侧的红冲登记：红冲额逐行落到 {@link PurchaseInvoiceItem#getRedAmount()}，
 * 本表只做审计（谁在什么时候冲了哪张蓝字票、红字票号是多少）。
 *
 * <p><b>不改蓝字票的票面与状态</b>：红冲是另一张凭证的事实，改原金额会让
 * 「票面 − 已红冲 = 净额」这个审计恒等式消失。因此本表 {@code amount} 与
 * 蓝字票 {@code pms_purchase_invoice.amount} 是两个独立数字。
 */
@TableName("pms_purchase_invoice_red")
public class PurchaseInvoiceRed {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 单号 PH + yyyyMMdd + 6 位 */
    private String redNo;

    /** 被冲的蓝字发票 */
    private Long invoiceId;

    /** 蓝字发票号快照 */
    private String invoiceNo;

    private Long supplierId;

    /** 供应商名称快照（改名不回刷） */
    private String supplierName;

    /** 红字发票号（手填） */
    private String redInvoiceNo;

    private LocalDate redDate;

    /** 红冲不含税金额 = Σ 明细 */
    private BigDecimal amount;

    /** 税率快照（取自蓝字票） */
    private BigDecimal taxRate;

    /** 红冲税额 = 金额 × 税率 / 100 */
    private BigDecimal taxAmount;

    private Integer itemCount;

    private String reason;

    private String createdBy;

    private LocalDateTime createdAt;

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

    public String getRedNo() {
        return redNo;
    }

    public void setRedNo(String redNo) {
        this.redNo = redNo;
    }

    public Long getInvoiceId() {
        return invoiceId;
    }

    public void setInvoiceId(Long invoiceId) {
        this.invoiceId = invoiceId;
    }

    public String getInvoiceNo() {
        return invoiceNo;
    }

    public void setInvoiceNo(String invoiceNo) {
        this.invoiceNo = invoiceNo;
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

    public String getRedInvoiceNo() {
        return redInvoiceNo;
    }

    public void setRedInvoiceNo(String redInvoiceNo) {
        this.redInvoiceNo = redInvoiceNo;
    }

    public LocalDate getRedDate() {
        return redDate;
    }

    public void setRedDate(LocalDate redDate) {
        this.redDate = redDate;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public BigDecimal getTaxRate() {
        return taxRate;
    }

    public void setTaxRate(BigDecimal taxRate) {
        this.taxRate = taxRate;
    }

    public BigDecimal getTaxAmount() {
        return taxAmount;
    }

    public void setTaxAmount(BigDecimal taxAmount) {
        this.taxAmount = taxAmount;
    }

    public Integer getItemCount() {
        return itemCount;
    }

    public void setItemCount(Integer itemCount) {
        this.itemCount = itemCount;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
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
