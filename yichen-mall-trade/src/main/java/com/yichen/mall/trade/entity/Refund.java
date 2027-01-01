package com.yichen.mall.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 退款单（对应表 oms_refund）。
 *
 * <p>一张单承载申请、审核、退款流水三件事：申请时落 {@code status=待审核}，
 * 审核通过后写 {@code channel/channelRefundNo/refundTime}，就是这次退款的资金凭证。
 */
@TableName("oms_refund")
public class Refund {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 退款单号 */
    private String refundNo;

    private Long orderId;

    private String orderNo;

    /** 申请人 userId（游客为负数） */
    private Long userId;

    /** 本次售后金额：明细单价×数量求和；整单退款时等于订单实付金额 */
    private BigDecimal amount;

    /** 退款原因（申请当时的名称快照，字典改名不回刷） */
    private String reason;

    /** 售后原因字典编码（M28），历史单为空 */
    private String reasonCode;

    /** 补充说明 */
    private String description;

    /** 0待审核 1已退款 2已拒绝 3已撤销 4待买家退货 5待商家收货 6待商家补发 7换货完成 8待买家补款 9已超时关闭 */
    private Integer status;

    /** 申请时订单状态，拒绝/撤销回退用 */
    private Integer orderStatusBefore;

    /** 拒绝理由 */
    private String rejectReason;

    /** 关闭原因（M86 超时自动关闭时写，其它状态为空） */
    private String closeReason;

    /** 关闭时间（M86） */
    private LocalDateTime closeTime;

    private String channel;

    private String channelRefundNo;

    private LocalDateTime applyTime;

    private LocalDateTime auditTime;

    private LocalDateTime refundTime;

    /** 审核人 */
    private String operator;


    /** 1仅退款 2退货退款 3换货 */
    private Integer refundType;

    /** 明细行数 */
    private Integer itemCount;

    /** 退款件数（数量合计） */
    private Integer quantityTotal;

    /** 退货物流公司 */
    private String returnCompany;

    /** 退货运单号 */
    private String returnTrackingNo;

    /** 买家填写退货物流时间 */
    private LocalDateTime returnTime;

    /** 商家确认收货时间 */
    private LocalDateTime receiveTime;

    /** 收货确认人 */
    private String receiveOperator;

    /** 换货补发快递公司 */
    private String reshipCompany;

    /** 换货补发运单号 */
    private String reshipTrackingNo;

    /** 换货补发时间 */
    private LocalDateTime reshipTime;

    /** 换规格差价金额（正数）；NULL 表示无差价 */
    private BigDecimal diffAmount;

    /** 差价方向：1 退差价（M17）/ 2 补收差价（M18）；无差价时无意义 */
    private Integer diffDirection;

    /** 差价退款渠道单号 */
    private String diffRefundNo;

    /** 差价退款完成时间 */
    private LocalDateTime diffRefundTime;

    /** 补收差价到账时间（支付成功或商家线下确认） */
    private LocalDateTime diffPayTime;

    /** 退货轨迹最近一次同步时间（M38，空 = 从未同步） */
    private LocalDateTime returnTraceSyncedAt;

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

    public String getRefundNo() {
        return refundNo;
    }

    public void setRefundNo(String refundNo) {
        this.refundNo = refundNo;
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

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public String getReason() {
        return reason;
    }

    public String getReasonCode() {
        return reasonCode;
    }

    public void setReasonCode(String reasonCode) {
        this.reasonCode = reasonCode;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Integer getOrderStatusBefore() {
        return orderStatusBefore;
    }

    public void setOrderStatusBefore(Integer orderStatusBefore) {
        this.orderStatusBefore = orderStatusBefore;
    }

    public String getRejectReason() {
        return rejectReason;
    }

    public void setRejectReason(String rejectReason) {
        this.rejectReason = rejectReason;
    }

    public String getCloseReason() {
        return closeReason;
    }

    public void setCloseReason(String closeReason) {
        this.closeReason = closeReason;
    }

    public LocalDateTime getCloseTime() {
        return closeTime;
    }

    public void setCloseTime(LocalDateTime closeTime) {
        this.closeTime = closeTime;
    }

    public String getChannel() {
        return channel;
    }

    public void setChannel(String channel) {
        this.channel = channel;
    }

    public String getChannelRefundNo() {
        return channelRefundNo;
    }

    public void setChannelRefundNo(String channelRefundNo) {
        this.channelRefundNo = channelRefundNo;
    }

    public LocalDateTime getApplyTime() {
        return applyTime;
    }

    public void setApplyTime(LocalDateTime applyTime) {
        this.applyTime = applyTime;
    }

    public LocalDateTime getAuditTime() {
        return auditTime;
    }

    public void setAuditTime(LocalDateTime auditTime) {
        this.auditTime = auditTime;
    }

    public LocalDateTime getRefundTime() {
        return refundTime;
    }

    public void setRefundTime(LocalDateTime refundTime) {
        this.refundTime = refundTime;
    }

    public String getOperator() {
        return operator;
    }

    public void setOperator(String operator) {
        this.operator = operator;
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

    public Integer getRefundType() {
        return refundType;
    }

    public void setRefundType(Integer refundType) {
        this.refundType = refundType;
    }

    public Integer getItemCount() {
        return itemCount;
    }

    public void setItemCount(Integer itemCount) {
        this.itemCount = itemCount;
    }

    public Integer getQuantityTotal() {
        return quantityTotal;
    }

    public void setQuantityTotal(Integer quantityTotal) {
        this.quantityTotal = quantityTotal;
    }

    public String getReturnCompany() {
        return returnCompany;
    }

    public void setReturnCompany(String returnCompany) {
        this.returnCompany = returnCompany;
    }

    public String getReturnTrackingNo() {
        return returnTrackingNo;
    }

    public void setReturnTrackingNo(String returnTrackingNo) {
        this.returnTrackingNo = returnTrackingNo;
    }

    public LocalDateTime getReturnTime() {
        return returnTime;
    }

    public void setReturnTime(LocalDateTime returnTime) {
        this.returnTime = returnTime;
    }

    public LocalDateTime getReceiveTime() {
        return receiveTime;
    }

    public void setReceiveTime(LocalDateTime receiveTime) {
        this.receiveTime = receiveTime;
    }

    public String getReceiveOperator() {
        return receiveOperator;
    }

    public void setReceiveOperator(String receiveOperator) {
        this.receiveOperator = receiveOperator;
    }

    public String getReshipCompany() {
        return reshipCompany;
    }

    public void setReshipCompany(String reshipCompany) {
        this.reshipCompany = reshipCompany;
    }

    public String getReshipTrackingNo() {
        return reshipTrackingNo;
    }

    public void setReshipTrackingNo(String reshipTrackingNo) {
        this.reshipTrackingNo = reshipTrackingNo;
    }

    public LocalDateTime getReshipTime() {
        return reshipTime;
    }

    public void setReshipTime(LocalDateTime reshipTime) {
        this.reshipTime = reshipTime;
    }

    public BigDecimal getDiffAmount() {
        return diffAmount;
    }

    public void setDiffAmount(BigDecimal diffAmount) {
        this.diffAmount = diffAmount;
    }

    public String getDiffRefundNo() {
        return diffRefundNo;
    }

    public void setDiffRefundNo(String diffRefundNo) {
        this.diffRefundNo = diffRefundNo;
    }

    public LocalDateTime getDiffRefundTime() {
        return diffRefundTime;
    }

    public void setDiffRefundTime(LocalDateTime diffRefundTime) {
        this.diffRefundTime = diffRefundTime;
    }

    public Integer getDiffDirection() {
        return diffDirection;
    }

    public void setDiffDirection(Integer diffDirection) {
        this.diffDirection = diffDirection;
    }

    public LocalDateTime getDiffPayTime() {
        return diffPayTime;
    }

    public void setDiffPayTime(LocalDateTime diffPayTime) {
        this.diffPayTime = diffPayTime;
    }

    public LocalDateTime getReturnTraceSyncedAt() {
        return returnTraceSyncedAt;
    }

    public void setReturnTraceSyncedAt(LocalDateTime returnTraceSyncedAt) {
        this.returnTraceSyncedAt = returnTraceSyncedAt;
    }
}
