package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;

/**
 * 采购发票明细（M77，对应表 {@code pms_purchase_invoice_item}）。
 *
 * <p>一行 = 一张到货单的<b>本次开票金额（不含税）</b>。一张到货单可分多次开票（多行分属不同发票），
 * 累计开票额不得超过该单入库金额 + 容差；到货单金额仍由 M61 口径现算，明细里<b>只存开票额</b>，
 * 不存入库金额快照（否则「到货金额待补 → 补上成本价」后两套数打架）。
 */
@TableName("pms_purchase_invoice_item")
public class PurchaseInvoiceItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long invoiceId;

    private Long receiptId;

    /** 到货单号快照（到货单改名/删除也能读） */
    private String receiptNo;

    /** 本次开票金额（不含税，> 0） */
    private BigDecimal invoiceAmount;

    /** 行序（入参顺序，1 起） */
    private Integer sortNo;

    private Long tenantId;

    @TableLogic
    private Integer deleted;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getInvoiceId() {
        return invoiceId;
    }

    public void setInvoiceId(Long invoiceId) {
        this.invoiceId = invoiceId;
    }

    public Long getReceiptId() {
        return receiptId;
    }

    public void setReceiptId(Long receiptId) {
        this.receiptId = receiptId;
    }

    public String getReceiptNo() {
        return receiptNo;
    }

    public void setReceiptNo(String receiptNo) {
        this.receiptNo = receiptNo;
    }

    public BigDecimal getInvoiceAmount() {
        return invoiceAmount;
    }

    public void setInvoiceAmount(BigDecimal invoiceAmount) {
        this.invoiceAmount = invoiceAmount;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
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
