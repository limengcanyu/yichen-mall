package com.yichen.mall.payment.channel;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.entity.PayRecord;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 模拟支付渠道：不走真实资金流，本地/测试环境闭环用。
 *
 * <p>prepay 返回模拟收银台参数；回调报文为 {@code {"payNo":"..."}}。
 * 生产环境不会启用该渠道（见 application.yml 中 enabled 渠道配置预留）。
 */
@Component
public class MockPaymentChannel implements PaymentChannel {

    @Override
    public String getType() {
        return "mock";
    }

    @Override
    public Map<String, Object> prepay(PayRecord payRecord) {
        Map<String, Object> params = new HashMap<>();
        params.put("channel", getType());
        params.put("payNo", payRecord.getPayNo());
        params.put("amount", payRecord.getAmount());
        params.put("cashierUrl", "/mock/cashier/" + payRecord.getPayNo());
        params.put("tip", "模拟支付：调用 POST /api/payments/" + payRecord.getPayNo() + "/confirm 完成支付");
        return params;
    }

    @Override
    public String parseNotify(String callbackBody) {
        if (callbackBody == null || !callbackBody.contains("payNo")) {
            throw new BizException("模拟支付回调报文非法");
        }
        String payNo = callbackBody.replaceAll(".*\"payNo\"\\s*:\\s*\"([^\"]+)\".*", "$1");
        if (payNo.equals(callbackBody)) {
            throw new BizException("模拟支付回调报文缺少 payNo");
        }
        return payNo;
    }
}
