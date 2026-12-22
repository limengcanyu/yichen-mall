package com.yichen.mall.payment.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.channel.PaymentChannel;
import com.yichen.mall.payment.channel.PaymentNotify;
import com.yichen.mall.payment.entity.PayRecord;
import com.yichen.mall.trade.service.RefundDiffPayService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 换货补款的两条支付侧链路：预下单只读构造 PayRecord 视图，回调先验签再交交易域复核。
 */
class DiffPayGatewayAndNotifyTest {

    private static PaymentChannel channel(String type) {
        PaymentChannel channel = mock(PaymentChannel.class);
        when(channel.getType()).thenReturn(type);
        return channel;
    }

    @Test
    void prepayBuildsReadOnlyViewAndDelegates() {
        PaymentChannel mockChannel = channel("mock");
        when(mockChannel.prepay(any())).thenReturn(Map.of("payNo", "R1P"));
        PaymentDiffPayGateway gateway = new PaymentDiffPayGateway(List.of(mockChannel));

        Map<String, Object> result = gateway.prepay("R1P", new BigDecimal("12.50"), "mock");

        assertEquals("R1P", result.get("payNo"));
        ArgumentCaptor<PayRecord> captor = ArgumentCaptor.forClass(PayRecord.class);
        verify(mockChannel).prepay(captor.capture());
        PayRecord view = captor.getValue();
        assertEquals("R1P", view.getPayNo());
        assertEquals("mock", view.getChannel());
        assertEquals(new BigDecimal("12.50"), view.getAmount());
        assertEquals(0, view.getStatus());
    }

    @Test
    void prepayRejectsUnknownChannel() {
        PaymentDiffPayGateway gateway = new PaymentDiffPayGateway(List.of(channel("mock")));

        BizException e = assertThrows(BizException.class,
                () -> gateway.prepay("R1P", BigDecimal.ONE, "alipay"));

        assertTrue(e.getMessage().contains("不支持的支付渠道"), e.getMessage());
    }

    @Test
    void prepayRejectsNonPositiveAmount() {
        PaymentChannel mockChannel = channel("mock");
        PaymentDiffPayGateway gateway = new PaymentDiffPayGateway(List.of(mockChannel));

        assertTrue(assertThrows(BizException.class,
                () -> gateway.prepay("R1P", null, "mock")).getMessage().contains("必须大于 0"));
        assertTrue(assertThrows(BizException.class,
                () -> gateway.prepay("R1P", BigDecimal.ZERO, "mock")).getMessage().contains("必须大于 0"));
        verify(mockChannel, never()).prepay(any());
    }

    @Test
    void notifyPassesParsedDetailToTradeDomain() {
        PaymentChannel mockChannel = channel("mock");
        PaymentNotify notify = new PaymentNotify("R1P", new BigDecimal("12.50"), 1735000000L, "n1");
        when(mockChannel.parseNotifyDetail("body")).thenReturn(notify);
        RefundDiffPayService refundDiffPayService = mock(RefundDiffPayService.class);
        when(refundDiffPayService.handleNotify("R1P", "mock", new BigDecimal("12.50"), "body"))
                .thenReturn("success");
        DiffPayNotifyService service = new DiffPayNotifyService(List.of(mockChannel), refundDiffPayService);

        assertEquals("success", service.handle("mock", "body"));
        verify(refundDiffPayService)
                .handleNotify("R1P", "mock", new BigDecimal("12.50"), "body");
    }

    @Test
    void notifyRejectsUnknownChannel() {
        RefundDiffPayService refundDiffPayService = mock(RefundDiffPayService.class);
        DiffPayNotifyService service = new DiffPayNotifyService(List.of(channel("mock")), refundDiffPayService);

        BizException e = assertThrows(BizException.class, () -> service.handle("wechat", "body"));

        assertTrue(e.getMessage().contains("不支持的支付渠道"), e.getMessage());
        verify(refundDiffPayService, never()).handleNotify(anyString(), anyString(), any(), anyString());
    }

    @Test
    void notifyRejectsMissingPayNo() {
        PaymentChannel mockChannel = channel("mock");
        when(mockChannel.parseNotifyDetail("body"))
                .thenReturn(new PaymentNotify("  ", null, null, null));
        RefundDiffPayService refundDiffPayService = mock(RefundDiffPayService.class);
        DiffPayNotifyService service = new DiffPayNotifyService(List.of(mockChannel), refundDiffPayService);

        BizException e = assertThrows(BizException.class, () -> service.handle("mock", "body"));

        assertTrue(e.getMessage().contains("缺少补款单号"), e.getMessage());
        verify(refundDiffPayService, never()).handleNotify(anyString(), anyString(), any(), anyString());
    }

    @Test
    void notifyRejectsNullPayNo() {
        PaymentChannel mockChannel = channel("mock");
        when(mockChannel.parseNotifyDetail("body"))
                .thenReturn(new PaymentNotify(null, null, null, null));
        RefundDiffPayService refundDiffPayService = mock(RefundDiffPayService.class);
        DiffPayNotifyService service = new DiffPayNotifyService(List.of(mockChannel), refundDiffPayService);

        assertThrows(BizException.class, () -> service.handle("mock", "body"));
    }
}
