package com.yichen.mall.payment;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.channel.MockPaymentChannel;
import com.yichen.mall.payment.config.MockPaymentProperties;
import com.yichen.mall.payment.enums.PayChannelType;
import com.yichen.mall.payment.enums.PayRecordStatus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 支付域纯逻辑单测：渠道解析、回调报文解析、状态解析（不依赖数据库，CI 友好）。
 */
class PaymentDomainTest {

    /** 这里只验证报文解析分支，验签由 MockPaymentChannelTest 单独覆盖。 */
    private MockPaymentChannel unsignedChannel() {
        MockPaymentProperties properties = new MockPaymentProperties();
        properties.setVerifySign(false);
        return new MockPaymentChannel(properties);
    }

    @Test
    void channelTypeParse() {
        assertEquals(PayChannelType.MOCK, PayChannelType.of("mock"));
        assertEquals(PayChannelType.WECHAT, PayChannelType.of("wechat"));
        assertEquals(PayChannelType.ALIPAY, PayChannelType.of("alipay"));
        assertEquals(PayChannelType.MOCK, PayChannelType.of("MOCK"), "渠道编码应大小写不敏感");
    }

    @Test
    void channelTypeUnknownRejected() {
        assertThrows(BizException.class, () -> PayChannelType.of("unionpay"));
        assertThrows(BizException.class, () -> PayChannelType.of(null));
        assertThrows(BizException.class, () -> PayChannelType.of(""));
    }

    @Test
    void mockChannelParseNotify() {
        MockPaymentChannel channel = unsignedChannel();
        assertEquals("P202612041200000001", channel.parseNotify("{\"payNo\":\"P202612041200000001\"}"));
        assertEquals("P1", channel.parseNotify("{\"amount\":1,\"payNo\":\"P1\",\"extra\":{}}"), "含多余字段也能解析");
    }

    @Test
    void mockChannelParseNotifyRejectsBadBody() {
        MockPaymentChannel channel = unsignedChannel();
        assertThrows(BizException.class, () -> channel.parseNotify(null));
        assertThrows(BizException.class, () -> channel.parseNotify("{}"));
        assertThrows(BizException.class, () -> channel.parseNotify("not-json"));
    }

    @Test
    void payRecordStatusParse() {
        assertEquals(PayRecordStatus.PENDING, PayRecordStatus.of(0));
        assertEquals(PayRecordStatus.SUCCESS, PayRecordStatus.of(1));
        assertEquals(PayRecordStatus.CLOSED, PayRecordStatus.of(3));
        assertThrows(IllegalArgumentException.class, () -> PayRecordStatus.of(9));
    }
}
