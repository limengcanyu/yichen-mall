package com.yichen.mall.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 销项发票红冲登记单（对应表 oms_order_invoice_red，M81）。
 *
 * <p>一张红冲单 = 一次红冲登记：金额 + 红字发票号 + 红冲日期 + 原因，登记即财务事实，
 * **不可撤销、不可删除、不可修改**（记错走「再开蓝票 + 再冲」的正规路径）。
 *
 * <p>红冲不改被冲蓝票的 {@code amount} 与 {@code status}：票面金额是开票事实、红冲是另一张凭证的事实，
 * 「票面 − 红冲 = 净额」这个审计恒等式靠两张表并列成立，不靠改写历史。
 */
@TableName("oms_order_invoice_red")
public class OrderInvoiceRed {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 红冲单号 RC + yyyyMMdd + 6 位当日序号 */
    private String redNo;

    /** 被冲的销项发票（oms_order_invoice.id） */
    private Long invoiceId;

    private Long orderId;

    private String orderNo;

    /** 被冲蓝票号快照 */
    private String invoiceNo;

    /** 本次红冲金额（价税合计） */
    private BigDecimal amount;

    /** 红字发票号（税控系统出具） */
    private String redInvoiceNo;

    private LocalDate redDate;

    /** 红冲原因 2~100 字 */
    private String reason;

    private String createdBy;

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

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    public String getOrderNo() {
        return orderNo;
    }

    public void setOrderNo(String orderNo) {
        this.orderNo = orderNo;
    }

    public String getInvoiceNo() {
        return invoiceNo;
    }

    public void setInvoiceNo(String invoiceNo) {
        this.invoiceNo = invoiceNo;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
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
