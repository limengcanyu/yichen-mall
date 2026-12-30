package com.yichen.mall.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 订单开票申请（对应表 oms_order_invoice，M78）。
 *
 * <p>销项发票：买家对已付款订单申请开票，管理端开票或驳回，买家可撤销。
 * 一张订单同时最多一张有效申请（{@code status} 0 待开票 / 1 已开票），
 * 驳回(2)与撤销(3)是终态、可重新申请。
 *
 * <p>与采购发票（M77 {@code pms_purchase_invoice}）没有任何勾稽：那一张是进项、这一张是销项，
 * 金额口径互不引用。
 */
@TableName("oms_order_invoice")
public class OrderInvoice {

    /** 待开票 */
    public static final int STATUS_PENDING = 0;
    /** 已开票（终态） */
    public static final int STATUS_ISSUED = 1;
    /** 已驳回（终态，买家可重新申请） */
    public static final int STATUS_REJECTED = 2;
    /** 已撤销（终态，买家可重新申请） */
    public static final int STATUS_CANCELED = 3;

    /** 个人抬头 */
    public static final int TITLE_PERSONAL = 1;
    /** 企业抬头 */
    public static final int TITLE_COMPANY = 2;

    /** 电子普通发票 */
    public static final int TYPE_NORMAL = 1;
    /** 增值税专用发票（只对企业开放） */
    public static final int TYPE_SPECIAL = 2;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long orderId;

    /** 订单号快照：订单号本身不变，落一份便于台账检索与导出 */
    private String orderNo;

    /** 下单人：买家侧归属校验用（游客为负数） */
    private Long userId;

    /** 1 个人 / 2 企业 */
    private Integer titleType;

    private String title;

    /** 企业必填、个人必须为空 */
    private String taxNo;

    private String email;

    /** 1 电子普票 / 2 专票 */
    private Integer invoiceType;

    /** 申请时的实付净额快照（价税合计口径，含运费） */
    private BigDecimal amount;

    /** 0 待开票 / 1 已开票 / 2 已驳回 / 3 已撤销 */
    private Integer status;

    private String invoiceNo;

    private String invoiceUrl;

    private LocalDate issuedAt;

    private String issuedBy;

    private String rejectReason;

    private LocalDateTime rejectedAt;

    private String rejectedBy;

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

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Integer getTitleType() {
        return titleType;
    }

    public void setTitleType(Integer titleType) {
        this.titleType = titleType;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getTaxNo() {
        return taxNo;
    }

    public void setTaxNo(String taxNo) {
        this.taxNo = taxNo;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public Integer getInvoiceType() {
        return invoiceType;
    }

    public void setInvoiceType(Integer invoiceType) {
        this.invoiceType = invoiceType;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public String getInvoiceNo() {
        return invoiceNo;
    }

    public void setInvoiceNo(String invoiceNo) {
        this.invoiceNo = invoiceNo;
    }

    public String getInvoiceUrl() {
        return invoiceUrl;
    }

    public void setInvoiceUrl(String invoiceUrl) {
        this.invoiceUrl = invoiceUrl;
    }

    public LocalDate getIssuedAt() {
        return issuedAt;
    }

    public void setIssuedAt(LocalDate issuedAt) {
        this.issuedAt = issuedAt;
    }

    public String getIssuedBy() {
        return issuedBy;
    }

    public void setIssuedBy(String issuedBy) {
        this.issuedBy = issuedBy;
    }

    public String getRejectReason() {
        return rejectReason;
    }

    public void setRejectReason(String rejectReason) {
        this.rejectReason = rejectReason;
    }

    public LocalDateTime getRejectedAt() {
        return rejectedAt;
    }

    public void setRejectedAt(LocalDateTime rejectedAt) {
        this.rejectedAt = rejectedAt;
    }

    public String getRejectedBy() {
        return rejectedBy;
    }

    public void setRejectedBy(String rejectedBy) {
        this.rejectedBy = rejectedBy;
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
