package com.yichen.mall.payment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * 创建支付单请求。
 */
public class PaymentCreateRequest {

    @NotNull(message = "orderId 订单ID不能为空")
    private Long orderId;

    /** 支付渠道：mock/wechat/alipay */
    @NotBlank(message = "channel 支付渠道不能为空")
    private String channel;

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    public String getChannel() {
        return channel;
    }

    public void setChannel(String channel) {
        this.channel = channel;
    }
}
