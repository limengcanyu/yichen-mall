package com.yichen.payment.channel;

import com.yichen.common.exception.BizException;
import com.yichen.payment.entity.PayRecord;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 微信支付渠道（V3 API）：占位实现，M4/M5 阶段接入真实商户号后补全。
 */
@Component
public class WechatPaymentChannel implements PaymentChannel {

    @Override
    public String getType() {
        return "wechat";
    }

    @Override
    public Map<String, Object> prepay(PayRecord payRecord) {
        throw new BizException("微信支付渠道尚未接入，请使用模拟支付");
    }

    @Override
    public String parseNotify(String callbackBody) {
        throw new BizException("微信支付渠道尚未接入");
    }
}
