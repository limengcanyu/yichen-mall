package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;

/**
 * 采购红字发票明细（M82，对应表 {@code pms_purchase_invoice_red_item}）。
 *
 * <p>一行 = 某条蓝字明细（一张到货单）的本次红冲额。额度锚点是被冲的
 * {@link PurchaseInvoiceItem}，本表只是审计副本，<b>不参与任何额度计算</b>——
 * 已红冲额唯一取自 {@link PurchaseInvoiceItem#getRedAmount()}（同 M59 的 {@code returned_qty}）。
 */
@TableName("pms_purchase_invoice_red_item")
public class PurchaseInvoiceRedItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long redId;

    /** 被冲的蓝字明细行 ID */
    private Long invoiceItemId;

    private Long receiptId;

    /** 到货单号快照 */
    private String receiptNo;

    /** 本行红冲额（不含税，> 0） */
    private BigDecimal amount;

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

    public Long getRedId() {
        return redId;
    }

    public void setRedId(Long redId) {
        this.redId = redId;
    }

    public Long getInvoiceItemId() {
        return invoiceItemId;
    }

    public void setInvoiceItemId(Long invoiceItemId) {
        this.invoiceItemId = invoiceItemId;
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

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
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
