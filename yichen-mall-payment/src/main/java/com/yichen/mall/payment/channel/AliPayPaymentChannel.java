package com.yichen.mall.payment.channel;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.entity.PayRecord;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 支付宝渠道：占位实现，后续接入沙箱环境后补全。
 */
@Component
public class AliPayPaymentChannel implements PaymentChannel {

    @Override
    public String getType() {
        return "alipay";
    }

    @Override
    public Map<String, Object> prepay(PayRecord payRecord) {
        throw new BizException("支付宝渠道尚未接入，请使用模拟支付");
    }

    @Override
    public String parseNotify(String callbackBody) {
        throw new BizException("支付宝渠道尚未接入");
    }
}
