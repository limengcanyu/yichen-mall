package com.yichen.mall.trade.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 下单请求：基于购物车中勾选的 SKU。
 *
 * <p>收货信息为可选快照：会员从地址簿选择后随请求提交，游客可手填；
 * 下单时写入订单，后续修改地址簿不影响历史订单。
 */
public class OrderCreateRequest {

    @NotEmpty(message = "请选择要结算的商品")
    @Size(max = 100, message = "一次最多结算 100 种商品")
    private List<@NotNull(message = "SKU ID 不能为空") Long> skuIds;

    private String remark;

    @Size(max = 32, message = "收货人过长")
    private String receiverName;

    @Size(max = 20, message = "收货电话过长")
    private String receiverPhone;

    @Size(max = 255, message = "收货地址过长")
    private String receiverAddress;

    /** 要使用的用户券 ID（{@code /api/coupons/mine} 返回的 userCouponId），空表示不用券 */
    private Long userCouponId;

    /** 要使用的积分数量（100 的整数倍，M32）：超过可用或上限时服务端向下收敛，游客传非 0 报错 */
    private Integer pointsUsed;

    public List<Long> getSkuIds() {
        return skuIds;
    }

    public void setSkuIds(List<Long> skuIds) {
        this.skuIds = skuIds;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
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

    public Long getUserCouponId() {
        return userCouponId;
    }

    public void setUserCouponId(Long userCouponId) {
        this.userCouponId = userCouponId;
    }

    public Integer getPointsUsed() {
        return pointsUsed;
    }

    public void setPointsUsed(Integer pointsUsed) {
        this.pointsUsed = pointsUsed;
    }
}
