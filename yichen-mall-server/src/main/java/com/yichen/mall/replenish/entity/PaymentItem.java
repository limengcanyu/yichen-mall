package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 付款冲销明细（M71）：一行 = 一笔钱冲一张到货单（一条应付）。
 *
 * <p>M80 起多了 {@code invoiceId}：见票付款的供应商按票付钱，
 * 一行 = 「这张票在这张到货单上的这一笔钱」；未开启见票付款的供应商恒为空（老行为不变）。
 *
 * <p>撤销付款时本表不动——金额统计按付款单 {@code status} 过滤，明细列是「当时冲了哪几张单」的留痕。
 */
@TableName("pms_payment_item")
public class PaymentItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long paymentId;

    /** 冲销的到货单 ID（一条应付 = 一张到货单） */
    private Long receiptId;

    /** 到货单号快照（少一次 join） */
    private String receiptNo;

    /** 冲销的采购发票 ID（M80 见票付款必填；未开启见票付款的供应商恒为 null） */
    private Long invoiceId;

    private BigDecimal amount;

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

    public Long getPaymentId() {
        return paymentId;
    }

    public void setPaymentId(Long paymentId) {
        this.paymentId = paymentId;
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

    public Long getInvoiceId() {
        return invoiceId;
    }

    public void setInvoiceId(Long invoiceId) {
        this.invoiceId = invoiceId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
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
