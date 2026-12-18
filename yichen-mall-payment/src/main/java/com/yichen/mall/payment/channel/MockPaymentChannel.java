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
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/**
 * 模拟支付渠道：不走真实资金流，本地/测试环境闭环用。
 *
 * <p>回调报文为 {@code {"payNo","amount","timestamp","nonce","sign"}}，签名原文
 * {@code payNo|amount|timestamp|nonce}（amount 归一为去尾零的普通小数），
 * 用 HMAC-SHA256 模拟真实渠道验签：金额被篡改、报文过期、随机串缺失都会验签失败。
 */
@Component
public class MockPaymentChannel implements PaymentChannel {

    private static final String SIGN_ALGORITHM = "HmacSHA256";
    private static final String FIELD_SEPARATOR = "|";
    private static final SecureRandom NONCE_RANDOM = new SecureRandom();

    private final MockPaymentProperties properties;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public MockPaymentChannel(MockPaymentProperties properties) {
        this.properties = properties;
    }

    @Override
    public String getType() {
        return "mock";
    }

    /**
     * 模拟退款：一步成功，返回可追溯的渠道退款号。
     *
     * <p>号码由支付单号派生，同一支付单重复退款拿到同一个号，
     * 与真实渠道按退款单号幂等的语义保持一致。
     */
    @Override
    public String refund(String payNo, BigDecimal amount) {
        if (payNo == null || payNo.isBlank()) {
            throw new BizException("退款缺少支付单号");
        }
        if (amount == null || amount.signum() <= 0) {
            throw new BizException("退款金额必须大于 0");
        }
        return "MRF" + payNo;
    }

    @Override
    public Map<String, Object> prepay(PayRecord payRecord) {
        long timestamp = Instant.now().getEpochSecond();
        String nonce = generateNonce();
        String amount = normalizeAmount(payRecord.getAmount());
        String sign = sign(payRecord.getPayNo(), amount, timestamp, nonce);

        Map<String, Object> notify = new HashMap<>();
        notify.put("payNo", payRecord.getPayNo());
        notify.put("amount", amount);
        notify.put("timestamp", timestamp);
        notify.put("nonce", nonce);
        notify.put("sign", sign);
        notify.put("body", toJson(notify));

        Map<String, Object> params = new HashMap<>();
        params.put("channel", getType());
        params.put("payNo", payRecord.getPayNo());
        params.put("amount", payRecord.getAmount());
        params.put("cashierUrl", "/mock/cashier/" + payRecord.getPayNo());
        params.put("notifyParams", notify);
        params.put("notifyBody", notify.get("body"));
        params.put("tip", "模拟支付：调用 POST /api/payments/" + payRecord.getPayNo() + "/confirm 完成支付");
        return params;
    }

    /**
     * 校验并解析回调详情：签名覆盖金额/时间戳/随机串，并校验报文时效。
     * 关闭验签时只取 payNo，供本地特殊调试场景使用。
     */
    @Override
    public PaymentNotify parseNotifyDetail(String callbackBody) {
        JsonNode root = readBody(callbackBody);
        String payNo = root.path("payNo").asText(null);
        if (payNo == null || payNo.isBlank()) {
            throw new BizException("模拟支付回调报文缺少 payNo");
        }
        if (!properties.isVerifySign()) {
            return new PaymentNotify(payNo, null, null, null);
        }

        String amountText = root.path("amount").asText(null);
        if (amountText == null || amountText.isBlank()) {
            throw new BizException("模拟支付回调报文缺少 amount");
        }
        BigDecimal amount;
        try {
            amount = new BigDecimal(amountText.strip());
        } catch (NumberFormatException e) {
            throw new BizException("模拟支付回调金额格式非法");
        }
        long timestamp = root.path("timestamp").asLong(0L);
        if (timestamp <= 0L) {
            throw new BizException("模拟支付回调报文缺少 timestamp");
        }
        String nonce = root.path("nonce").asText(null);
        if (nonce == null || nonce.isBlank()) {
            throw new BizException("模拟支付回调报文缺少 nonce");
        }
        long now = Instant.now().getEpochSecond();
        if (Math.abs(now - timestamp) > properties.getNotifyToleranceSeconds()) {
            throw new BizException("模拟支付回调已过期，请重新发起支付");
        }

        String sign = root.path("sign").asText(null);
        String expected = sign(payNo, normalizeAmount(amount), timestamp, nonce);
        if (sign == null || !MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                sign.getBytes(StandardCharsets.UTF_8))) {
            throw new BizException("模拟支付回调签名校验失败");
        }
        return new PaymentNotify(payNo, amount, timestamp, nonce);
    }

    @Override
    public String parseNotify(String callbackBody) {
        return parseNotifyDetail(callbackBody).payNo();
    }

    /** 生成回调签名：签名原文 {@code payNo|amount|timestamp|nonce}。 */
    public String sign(String payNo, String amount, long timestamp, String nonce) {
        String canonical = String.join(FIELD_SEPARATOR, payNo, amount, Long.toString(timestamp), nonce);
        try {
            Mac mac = Mac.getInstance(SIGN_ALGORITHM);
            mac.init(new SecretKeySpec(properties.getSignSecret().getBytes(StandardCharsets.UTF_8), SIGN_ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new BizException("模拟支付签名计算失败");
        }
    }

    /** 金额归一：去掉尾零并转普通小数串，避免 39.90 / 39.9 签出不同结果。 */
    public static String normalizeAmount(BigDecimal amount) {
        return amount.stripTrailingZeros().toPlainString();
    }

    private JsonNode readBody(String callbackBody) {
        if (callbackBody == null) {
            throw new BizException("模拟支付回调报文非法");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(callbackBody);
        } catch (JsonProcessingException | RuntimeException e) {
            throw new BizException("模拟支付回调报文非法");
        }
        if (root == null || !root.isObject()) {
            throw new BizException("模拟支付回调报文非法");
        }
        return root;
    }

    private String generateNonce() {
        byte[] bytes = new byte[8];
        NONCE_RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private String toJson(Map<String, Object> params) {
        try {
            return objectMapper.writeValueAsString(params);
        } catch (JsonProcessingException e) {
            throw new BizException("模拟支付回调报文生成失败");
        }
    }
}
