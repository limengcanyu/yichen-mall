package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 采购发票（M77，对应表 {@code pms_purchase_invoice}）。
 *
 * <p>一张发票只对一家供应商，明细是「一行 = 一张到货单的本次开票额」（{@link PurchaseInvoiceItem}）。
 * 金额是<b>登记时算定并落库</b>的：不含税金额 = Σ 明细，税额 = 不含税 × 税率 / 100（2 位 HALF_UP），
 * 价税合计 = 两者之和；改到货单金额、改成本价都不回刷历史发票。
 *
 * <p>作废只把 {@link #status} 置为 {@link #VOIDED}，不删行、不改明细——已开票额按 {@code status = 1}
 * 过滤后自然回落，到货单重新变成可开票。
 */
@TableName("pms_purchase_invoice")
public class PurchaseInvoice {

    public static final int ACTIVE = 1;
    public static final int VOIDED = 2;

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 供应商发票号（手填，同供应商内有效票不重复，作废后可重登） */
    private String invoiceNo;

    private Long supplierId;

    /** 供应商名称快照（改名不回刷） */
    private String supplierName;

    /** 开票日期（不许未来） */
    private LocalDate invoiceDate;

    /** 不含税金额 = Σ 明细开票金额 */
    private BigDecimal amount;

    /** 税率百分数（0/6/9/13） */
    private BigDecimal taxRate;

    /** 税额 = 不含税金额 × 税率 / 100 */
    private BigDecimal taxAmount;

    /** 价税合计 = 不含税金额 + 税额 */
    private BigDecimal totalAmount;

    /** 覆盖的到货单数（明细行数） */
    private Integer itemCount;

    /** 1 有效 2 已作废 */
    private Integer status;

    private String createdBy;

    private Long tenantId;

    private LocalDateTime createdAt;

    private String voidReason;

    private String voidedBy;

    private LocalDateTime voidedAt;

    private String remark;

    @TableLogic
    private Integer deleted;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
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

    public LocalDate getInvoiceDate() {
        return invoiceDate;
    }

    public void setInvoiceDate(LocalDate invoiceDate) {
        this.invoiceDate = invoiceDate;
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

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public void setTotalAmount(BigDecimal totalAmount) {
        this.totalAmount = totalAmount;
    }

    public Integer getItemCount() {
        return itemCount;
    }

    public void setItemCount(Integer itemCount) {
        this.itemCount = itemCount;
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

    public String getVoidReason() {
        return voidReason;
    }

    public void setVoidReason(String voidReason) {
        this.voidReason = voidReason;
    }

    public String getVoidedBy() {
        return voidedBy;
    }

    public void setVoidedBy(String voidedBy) {
        this.voidedBy = voidedBy;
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

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }
}
