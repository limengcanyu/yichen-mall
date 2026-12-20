package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.entity.Refund;
import com.yichen.mall.trade.entity.RefundPay;
import com.yichen.mall.trade.mapper.RefundMapper;
import com.yichen.mall.trade.mapper.RefundPayMapper;
import com.yichen.mall.trade.support.DiffPayWindow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 换货补款：建单复用、金额校验、幂等与线下收款。 */
class RefundDiffPayServiceTest {

    private static final Long USER_ID = 7L;
    private static final Long REFUND_ID = 900L;

    private RefundMapper refundMapper;
    private RefundPayMapper refundPayMapper;
    private ObjectProvider<DiffPayGateway> gatewayProvider;
    private DiffPayGateway gateway;
    private RefundDiffPayService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        refundMapper = mock(RefundMapper.class);
        refundPayMapper = mock(RefundPayMapper.class);
        gatewayProvider = mock(ObjectProvider.class);
        gateway = mock(DiffPayGateway.class);
        when(gatewayProvider.getIfAvailable()).thenReturn(gateway);
        when(gateway.prepay(anyString(), any(BigDecimal.class), anyString()))
                .thenReturn(Map.of("channel", "mock"));
        service = new RefundDiffPayService(refundMapper, refundPayMapper, gatewayProvider,
                new DiffPayWindow(72));
    }

    @Test
    void createReusesPendingPayOrder() {
        when(refundMapper.selectById(REFUND_ID)).thenReturn(waitDiffPayRefund());
        RefundPay pending = pay(RefundDiffPayService.PAY_PENDING, "mock");
        when(refundPayMapper.selectLatestByRefundId(REFUND_ID)).thenReturn(pending);

        Map<String, Object> result = service.create(USER_ID, REFUND_ID, "mock");

        assertEquals("RF1P", result.get("payNo"));
        assertEquals(0, new BigDecimal("10.00").compareTo((BigDecimal) result.get("amount")));
        assertNotNull(result.get("deadline"));
        verify(refundPayMapper, never()).insert(any(RefundPay.class));
    }

    @Test
    void createBuildsPayOrderWhenAbsent() {
        when(refundMapper.selectById(REFUND_ID)).thenReturn(waitDiffPayRefund());
        when(refundPayMapper.selectLatestByRefundId(REFUND_ID)).thenReturn(null);
        when(refundPayMapper.insert(any(RefundPay.class))).thenReturn(1);

        service.create(USER_ID, REFUND_ID, "mock");

        verify(refundPayMapper).insert(any(RefundPay.class));
        verify(gateway).prepay(eq("RF1P"), eq(new BigDecimal("10.00")), eq("mock"));
    }

    @Test
    void createRejectsWhenAlreadyPaid() {
        when(refundMapper.selectById(REFUND_ID)).thenReturn(waitDiffPayRefund());
        when(refundPayMapper.selectLatestByRefundId(REFUND_ID))
                .thenReturn(pay(RefundDiffPayService.PAY_PAID, "mock"));

        BizException ex = assertThrows(BizException.class,
                () -> service.create(USER_ID, REFUND_ID, "mock"));

        assertTrue(ex.getMessage().contains("已到账"));
        verify(gateway, never()).prepay(anyString(), any(), anyString());
    }

    @Test
    void confirmIsIdempotentWhenAlreadyPaid() {
        when(refundMapper.selectById(REFUND_ID)).thenReturn(waitDiffPayRefund());
        when(refundPayMapper.selectForUpdateByPayNo("RF1P"))
                .thenReturn(pay(RefundDiffPayService.PAY_PAID, "mock"));

        service.confirmByUser(USER_ID, REFUND_ID, "RF1P", "{}");

        verify(refundPayMapper, never()).markPaid(anyLong(), any(), anyString());
        verify(refundMapper, never()).transitToWaitReshipAfterDiffPay(anyLong(), any());
    }

    @Test
    void confirmMovesToWaitReship() {
        when(refundMapper.selectById(REFUND_ID)).thenReturn(waitDiffPayRefund());
        when(refundPayMapper.selectForUpdateByPayNo("RF1P"))
                .thenReturn(pay(RefundDiffPayService.PAY_PENDING, "mock"));
        when(refundPayMapper.markPaid(eq(1L), any(), anyString())).thenReturn(1);
        when(refundMapper.transitToWaitReshipAfterDiffPay(eq(REFUND_ID), any())).thenReturn(1);

        service.confirmByUser(USER_ID, REFUND_ID, "RF1P", "{}");

        verify(refundMapper).transitToWaitReshipAfterDiffPay(eq(REFUND_ID), any());
    }

    @Test
    void offlineCollectsAndTransits() {
        when(refundMapper.selectById(REFUND_ID)).thenReturn(waitDiffPayRefund());
        when(refundPayMapper.selectLatestByRefundId(REFUND_ID)).thenReturn(null);
        when(refundPayMapper.insert(any(RefundPay.class))).thenAnswer(inv -> {
            RefundPay saved = inv.getArgument(0);
            saved.setId(1L);
            return 1;
        });
        when(refundPayMapper.markOfflinePaid(eq(1L), any(), anyString())).thenReturn(1);
        when(refundMapper.transitToWaitReshipAfterDiffPay(eq(REFUND_ID), any())).thenReturn(1);

        service.offline(REFUND_ID, "微信转账 10 元", "admin");

        verify(refundPayMapper).markOfflinePaid(eq(1L), any(), eq("微信转账 10 元"));
        verify(refundMapper).transitToWaitReshipAfterDiffPay(eq(REFUND_ID), any());
    }

    @Test
    void notifyRejectsChannelMismatch() {
        when(refundPayMapper.selectForUpdateByPayNo("RF1P"))
                .thenReturn(pay(RefundDiffPayService.PAY_PENDING, "mock"));

        BizException ex = assertThrows(BizException.class,
                () -> service.handleNotify("RF1P", "wechat", new BigDecimal("10.00"), "{}"));

        assertTrue(ex.getMessage().contains("渠道"));
    }

    @Test
    void notifyRejectsAmountMismatch() {
        when(refundPayMapper.selectForUpdateByPayNo("RF1P"))
                .thenReturn(pay(RefundDiffPayService.PAY_PENDING, "mock"));

        BizException ex = assertThrows(BizException.class,
                () -> service.handleNotify("RF1P", "mock", new BigDecimal("9.99"), "{}"));

        assertTrue(ex.getMessage().contains("金额"));
    }

    @Test
    void notifyReturnsSuccessForDuplicateCallback() {
        when(refundPayMapper.selectForUpdateByPayNo("RF1P"))
                .thenReturn(pay(RefundDiffPayService.PAY_PAID, "mock"));

        assertEquals("success",
                service.handleNotify("RF1P", "mock", new BigDecimal("10.00"), "{}"));
        verify(refundPayMapper, never()).markPaid(anyLong(), any(), anyString());
    }

    @Test
    void statusReturnsNullBeforeAnyPayOrder() {
        when(refundMapper.selectById(REFUND_ID)).thenReturn(waitDiffPayRefund());
        when(refundPayMapper.selectLatestByRefundId(REFUND_ID)).thenReturn(null);

        assertNull(service.status(USER_ID, REFUND_ID));
    }

    private Refund waitDiffPayRefund() {
        Refund refund = new Refund();
        refund.setId(REFUND_ID);
        refund.setUserId(USER_ID);
        refund.setRefundNo("RF1");
        refund.setOrderId(100L);
        refund.setOrderNo("OM1");
        refund.setRefundType(3);
        refund.setStatus(8);
        refund.setDiffDirection(RefundDiffPayService.DIRECTION_COLLECT);
        refund.setDiffAmount(new BigDecimal("10.00"));
        refund.setReceiveTime(LocalDateTime.now().minusHours(2));
        return refund;
    }

    private RefundPay pay(int status, String channel) {
        RefundPay pay = new RefundPay();
        pay.setId(1L);
        pay.setPayNo("RF1P");
        pay.setRefundId(REFUND_ID);
        pay.setChannel(channel);
        pay.setAmount(new BigDecimal("10.00"));
        pay.setStatus(status);
        return pay;
    }
}
