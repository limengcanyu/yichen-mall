package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 买家发起换货补款：选择支付渠道。
 */
@Schema(description = "换货补款下单")
public class DiffPayRequest {

    @Schema(description = "支付渠道", example = "mock",
            allowableValues = {"mock", "wechat", "alipay"}, requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请选择支付渠道")
    @Size(max = 16, message = "支付渠道过长")
    private String channel;

    public String getChannel() {
        return channel;
    }

    public void setChannel(String channel) {
        this.channel = channel;
    }
}
