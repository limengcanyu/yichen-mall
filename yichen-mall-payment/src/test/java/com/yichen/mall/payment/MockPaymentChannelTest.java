package com.yichen.mall.payment;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.channel.MockPaymentChannel;
import com.yichen.mall.payment.channel.PaymentNotify;
import com.yichen.mall.payment.config.MockPaymentProperties;
import com.yichen.mall.payment.entity.PayRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MOCK 渠道回调单测：签名覆盖 金额/时间戳/随机串，缺字段、改金额、超时、错签名都必须被拒。
 */
class MockPaymentChannelTest {

    private static final String PAY_NO = "P202612121200000001";
    private static final String NONCE = "abcdef0123456789";

    private MockPaymentChannel channel(boolean verifySign) {
        MockPaymentProperties properties = new MockPaymentProperties();
        properties.setVerifySign(verifySign);
        properties.setSignSecret("unit-test-secret");
        return new MockPaymentChannel(properties);
    }

    private PayRecord record() {
        PayRecord r = new PayRecord();
        r.setPayNo(PAY_NO);
        r.setAmount(new BigDecimal("10.00"));
        return r;
    }

    private String body(String payNo, String amount, long timestamp, String nonce, String sign) {
        return "{\"payNo\":\"" + payNo + "\",\"amount\":\"" + amount + "\",\"timestamp\":" + timestamp
                + ",\"nonce\":\"" + nonce + "\",\"sign\":\"" + sign + "\"}";
    }

    /** 签名原文里的金额是归一后的写法（10.00 → 10），这里跟着归一，模拟真实渠道行为。 */
    private String signedBody(MockPaymentChannel channel, String amount, long timestamp) {
        String normalized = MockPaymentChannel.normalizeAmount(new BigDecimal(amount));
        return body(PAY_NO, amount, timestamp, NONCE,
                channel.sign(PAY_NO, normalized, timestamp, NONCE));
    }

    @Test
    void prepayReturnsReplayableNotifyParams() {
        Map<String, Object> params = channel(true).prepay(record());

        assertEquals(PAY_NO, params.get("payNo"));
        @SuppressWarnings("unchecked")
        Map<String, Object> notify = (Map<String, Object>) params.get("notifyParams");
        assertEquals("10", notify.get("amount"), "金额应归一为去尾零写法");
        assertTrue(notify.containsKey("timestamp"));
        assertTrue(notify.containsKey("nonce"));
        assertTrue(notify.containsKey("sign"));
        // 回放的 body 必须直接被接受
        String parsed = channel(true).parseNotify(String.valueOf(notify.get("body")));
        assertEquals(PAY_NO, parsed);
    }

    @Test
    void signedNotifyCarriesAmountAndNonce() {
        MockPaymentChannel channel = channel(true);
        long ts = Instant.now().getEpochSecond();

        PaymentNotify notify = channel.parseNotifyDetail(signedBody(channel, "10.00", ts));

        assertEquals(PAY_NO, notify.payNo());
        assertEquals(0, new BigDecimal("10.00").compareTo(notify.amount()));
        assertEquals(ts, notify.timestamp());
        assertEquals(NONCE, notify.nonce());
    }

    @Test
    void tamperedAmountBreaksSignature() {
        MockPaymentChannel channel = channel(true);
        long ts = Instant.now().getEpochSecond();
        String signOfTen = channel.sign(PAY_NO, "10", ts, NONCE);

        // 用 10 元签好的报文把金额改成 0.01，签名必须对不上
        assertThrows(BizException.class,
                () -> channel.parseNotifyDetail(body(PAY_NO, "0.01", ts, NONCE, signOfTen)));
    }

    @Test
    void missingFieldsAreRejected() {
        MockPaymentChannel channel = channel(true);
        assertThrows(BizException.class, () -> channel.parseNotify("{\"payNo\":\"" + PAY_NO + "\"}"));

        long ts = Instant.now().getEpochSecond();
        String noNonce = "{\"payNo\":\"" + PAY_NO + "\",\"amount\":\"10\",\"timestamp\":" + ts + "}";
        assertThrows(BizException.class, () -> channel.parseNotify(noNonce));

        String noTimestamp = "{\"payNo\":\"" + PAY_NO + "\",\"amount\":\"10\",\"nonce\":\"" + NONCE + "\"}";
        assertThrows(BizException.class, () -> channel.parseNotify(noTimestamp));
    }

    @Test
    void expiredTimestampIsRejected() {
        MockPaymentChannel channel = channel(true);
        long old = Instant.now().getEpochSecond() - 3600;

        assertThrows(BizException.class, () -> channel.parseNotify(signedBody(channel, "10", old)));
    }

    @Test
    void invalidAmountFormatIsRejected() {
        MockPaymentChannel channel = channel(true);
        long ts = Instant.now().getEpochSecond();
        String sign = channel.sign(PAY_NO, "abc", ts, NONCE);

        assertThrows(BizException.class, () -> channel.parseNotify(body(PAY_NO, "abc", ts, NONCE, sign)));
    }

    @Test
    void wrongSignIsRejected() {
        MockPaymentChannel channel = channel(true);
        long ts = Instant.now().getEpochSecond();

        assertThrows(BizException.class, () -> channel.parseNotify(body(PAY_NO, "10", ts, NONCE, "deadbeef")));
    }

    @Test
    void malformedNotifyIsRejected() {
        assertThrows(BizException.class, () -> channel(true).parseNotify("not-json"));
    }

    @Test
    void verifySignDisabledAcceptsMinimalNotify() {
        PaymentNotify notify = channel(false).parseNotifyDetail("{\"payNo\":\"" + PAY_NO + "\"}");

        assertEquals(PAY_NO, notify.payNo());
        assertEquals(null, notify.amount());
    }
}
