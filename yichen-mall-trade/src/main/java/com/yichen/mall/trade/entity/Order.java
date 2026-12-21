package com.yichen.mall.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 订单主表。
 */
@TableName("oms_order")
public class Order {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String orderNo;

    private Long userId;

    private BigDecimal totalAmount;

    private BigDecimal payAmount;

    /** 已占用退款金额（含进行中售后单；拒绝/撤销时释放）。只装商品额，不含运费 */
    private BigDecimal refundedAmount;

    /** 已退运费：整单退款时一次性写入，不占售后退款额度（M29） */
    private BigDecimal refundedFreight;

    /** 运费（下单快照）：后台改规则不影响历史单（M29） */
    private BigDecimal freightAmount;

    /** 命中的满减活动 ID（未命中为空，M30） */
    private Long promotionId;

    /** 活动名称快照：活动改名/停用不回刷历史单（M30） */
    private String promotionName;

    /** 活动减免额：payAmount = totalAmount − promotionAmount − couponAmount + freightAmount（M30） */
    private BigDecimal promotionAmount;

    /** 使用的优惠券模板 ID（未用券为空） */
    private Long couponId;

    /** 使用的用户券 ID（未用券为空；取消/超时/整单退款时按它退券） */
    private Long userCouponId;

    /** 优惠金额：payAmount = totalAmount − promotionAmount − couponAmount + freightAmount */
    private BigDecimal couponAmount;

    /** 本单使用的积分数量（100 的整数倍，M32） */
    private Integer pointsUsed;

    /** 积分抵扣金额：pointsUsed / 100（M32） */
    private BigDecimal pointsAmount;

    /** 本单获得的积分（支付成功时写入，整单退款按它扣回，M32） */
    private Integer earnedPoints;

    /** 收货人快照（下单时写入，后续地址修改不影响历史订单） */
    private String receiverName;

    private String receiverPhone;

    private String receiverAddress;

    /** 0待支付 1已支付 2已发货 3已完成 4已取消 */
    private Integer status;

    private String remark;

    private LocalDateTime payTime;

    private LocalDateTime cancelTime;

    /** 确认收货时间：售后期限的锚点，仅「已完成」订单有值 */
    private LocalDateTime finishTime;

    /** 发货时间：自动确认收货的起算点，仅「已发货/已完成」订单有值 */
    private LocalDateTime shipTime;

    /** 承运商：发货时登记，历史订单为空 */
    private String shipCompany;

    /** 运单号：发货时登记，历史订单为空 */
    private String shipNo;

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

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public void setTotalAmount(BigDecimal totalAmount) {
        this.totalAmount = totalAmount;
    }

    public BigDecimal getPayAmount() {
        return payAmount;
    }

    public void setPayAmount(BigDecimal payAmount) {
        this.payAmount = payAmount;
    }

    public String getReceiverName() {
        return receiverName;
    }

    public void setReceiverName(String receiverName) {
        this.receiverName = receiverName;
    }

    public String getReceiverPhone() {
        return receiverPhone;
    }

    public void setReceiverPhone(String receiverPhone) {
        this.receiverPhone = receiverPhone;
    }

    public String getReceiverAddress() {
        return receiverAddress;
    }

    public void setReceiverAddress(String receiverAddress) {
        this.receiverAddress = receiverAddress;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public LocalDateTime getPayTime() {
        return payTime;
    }

    public void setPayTime(LocalDateTime payTime) {
        this.payTime = payTime;
    }

    public LocalDateTime getCancelTime() {
        return cancelTime;
    }

    public void setCancelTime(LocalDateTime cancelTime) {
        this.cancelTime = cancelTime;
    }

    public LocalDateTime getFinishTime() {
        return finishTime;
    }

    public void setFinishTime(LocalDateTime finishTime) {
        this.finishTime = finishTime;
    }

    public LocalDateTime getShipTime() {
        return shipTime;
    }

    public void setShipTime(LocalDateTime shipTime) {
        this.shipTime = shipTime;
    }

    public String getShipCompany() {
        return shipCompany;
    }

    public void setShipCompany(String shipCompany) {
        this.shipCompany = shipCompany;
    }

    public String getShipNo() {
        return shipNo;
    }

    public void setShipNo(String shipNo) {
        this.shipNo = shipNo;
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

    public BigDecimal getRefundedAmount() {
        return refundedAmount;
    }

    public void setRefundedAmount(BigDecimal refundedAmount) {
        this.refundedAmount = refundedAmount;
    }

    public BigDecimal getRefundedFreight() {
        return refundedFreight;
    }

    public void setRefundedFreight(BigDecimal refundedFreight) {
        this.refundedFreight = refundedFreight;
    }

    public BigDecimal getFreightAmount() {
        return freightAmount;
    }

    public void setFreightAmount(BigDecimal freightAmount) {
        this.freightAmount = freightAmount;
    }

    /**
     * 可退商品额 = 实付 − 运费。
     *
     * <p>售后额度、整单退款判定都只针对商品部分：运费单独走 {@code refunded_freight}，
     * 参与这里就会多退一份运费，也会让「运费占额度」这种口径泄漏到退款逻辑里。
     */
    public BigDecimal goodsPayable() {
        BigDecimal pay = payAmount == null ? BigDecimal.ZERO : payAmount;
        BigDecimal freight = freightAmount == null ? BigDecimal.ZERO : freightAmount;
        BigDecimal goods = pay.subtract(freight);
        return goods.signum() < 0 ? BigDecimal.ZERO : goods;
    }

    public Long getCouponId() {
        return couponId;
    }

    public void setCouponId(Long couponId) {
        this.couponId = couponId;
    }

    public Long getUserCouponId() {
        return userCouponId;
    }

    public void setUserCouponId(Long userCouponId) {
        this.userCouponId = userCouponId;
    }

    public BigDecimal getCouponAmount() {
        return couponAmount;
    }

    public void setCouponAmount(BigDecimal couponAmount) {
        this.couponAmount = couponAmount;
    }

    public Long getPromotionId() {
        return promotionId;
    }

    public void setPromotionId(Long promotionId) {
        this.promotionId = promotionId;
    }

    public String getPromotionName() {
        return promotionName;
    }

    public void setPromotionName(String promotionName) {
        this.promotionName = promotionName;
    }

    public BigDecimal getPromotionAmount() {
        return promotionAmount;
    }

    public void setPromotionAmount(BigDecimal promotionAmount) {
        this.promotionAmount = promotionAmount;
    }

    public Integer getPointsUsed() {
        return pointsUsed;
    }

    public void setPointsUsed(Integer pointsUsed) {
        this.pointsUsed = pointsUsed;
    }

    public BigDecimal getPointsAmount() {
        return pointsAmount;
    }

    public void setPointsAmount(BigDecimal pointsAmount) {
        this.pointsAmount = pointsAmount;
    }

    public Integer getEarnedPoints() {
        return earnedPoints;
    }

    public void setEarnedPoints(Integer earnedPoints) {
        this.earnedPoints = earnedPoints;
    }
}
