package com.yichen.mall.payment;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.channel.MockPaymentChannel;
import com.yichen.mall.payment.config.MockPaymentProperties;
import com.yichen.mall.payment.entity.PayRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** MOCK 渠道回调验签单测：未签名/错签名必须被拒，签名正确或显式关闭验签时放行。 */
class MockPaymentChannelTest {

    private static final String PAY_NO = "P202612121200000001";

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

    @Test
    void prepayReturnsNotifySignature() {
        Map<String, Object> params = channel(true).prepay(record());

        assertEquals(PAY_NO, params.get("payNo"));
        assertTrue(params.containsKey("notifySign"));
        assertEquals(channel(true).sign(PAY_NO), params.get("notifySign"));
    }

    @Test
    void signedNotifyIsAccepted() {
        MockPaymentChannel channel = channel(true);
        String body = "{\"payNo\":\"" + PAY_NO + "\",\"sign\":\"" + channel.sign(PAY_NO) + "\"}";

        assertEquals(PAY_NO, channel.parseNotify(body));
    }

    @Test
    void notifyWithoutSignIsRejected() {
        MockPaymentChannel channel = channel(true);
        String body = "{\"payNo\":\"" + PAY_NO + "\"}";

        assertThrows(BizException.class, () -> channel.parseNotify(body));
    }

    @Test
    void notifyWithWrongSignIsRejected() {
        MockPaymentChannel channel = channel(true);
        String body = "{\"payNo\":\"" + PAY_NO + "\",\"sign\":\"deadbeef\"}";

        assertThrows(BizException.class, () -> channel.parseNotify(body));
    }

    @Test
    void malformedNotifyIsRejected() {
        assertThrows(BizException.class, () -> channel(true).parseNotify("not-json"));
    }

    @Test
    void verifySignDisabledAcceptsUnsignedNotify() {
        assertEquals(PAY_NO, channel(false).parseNotify("{\"payNo\":\"" + PAY_NO + "\"}"));
    }
}
