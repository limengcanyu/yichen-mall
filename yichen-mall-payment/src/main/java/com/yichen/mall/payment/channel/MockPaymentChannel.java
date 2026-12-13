package com.yichen.mall.payment.channel;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.config.MockPaymentProperties;
import com.yichen.mall.payment.entity.PayRecord;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/**
 * 模拟支付渠道：不走真实资金流，本地/测试环境闭环用。
 *
 * <p>prepay 返回模拟收银台参数与回调签名；回调报文为
 * {@code {"payNo":"...","sign":"<HMAC-SHA256 hex>"}}。签名以 HMAC 方式模拟真实渠道验签，
 * 防止任意人直接伪造异步回调确认支付单。
 */
@Component
public class MockPaymentChannel implements PaymentChannel {

    private static final String SIGN_ALGORITHM = "HmacSHA256";

    private final MockPaymentProperties properties;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public MockPaymentChannel(MockPaymentProperties properties) {
        this.properties = properties;
    }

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
        params.put("notifySign", sign(payRecord.getPayNo()));
        params.put("tip", "模拟支付：调用 POST /api/payments/" + payRecord.getPayNo() + "/confirm 完成支付");
        return params;
    }

    /**
     * 校验并解析回调报文。签名校验开启时必须提供合法 sign；
     * 关闭时仅解析 payNo，供本地特殊调试场景使用。
     */
    @Override
    public String parseNotify(String callbackBody) {
        JsonNode root;
        try {
            root = objectMapper.readTree(callbackBody);
        } catch (JsonProcessingException | RuntimeException e) {
            throw new BizException("模拟支付回调报文非法");
        }
        if (root == null || !root.isObject()) {
            throw new BizException("模拟支付回调报文非法");
        }
        String payNo = root.path("payNo").asText(null);
        if (payNo == null || payNo.isBlank()) {
            throw new BizException("模拟支付回调报文缺少 payNo");
        }
        if (properties.isVerifySign()) {
            String sign = root.path("sign").asText(null);
            String expected = sign(payNo);
            if (sign == null || !MessageDigest.isEqual(
                    expected.getBytes(StandardCharsets.UTF_8),
                    sign.getBytes(StandardCharsets.UTF_8))) {
                throw new BizException("模拟支付回调签名校验失败");
            }
        }
        return payNo;
    }

    /** 生成回调签名（供 prepay 返回与测试构造合法报文）。 */
    public String sign(String payNo) {
        try {
            Mac mac = Mac.getInstance(SIGN_ALGORITHM);
            mac.init(new SecretKeySpec(properties.getSignSecret().getBytes(StandardCharsets.UTF_8), SIGN_ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(payNo.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new BizException("模拟支付签名计算失败");
        }
    }
}
