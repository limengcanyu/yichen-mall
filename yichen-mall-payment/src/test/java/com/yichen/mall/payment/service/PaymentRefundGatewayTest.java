package com.yichen.mall.payment.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.channel.PaymentChannel;
import com.yichen.mall.payment.entity.PayRecord;
import com.yichen.mall.payment.mapper.PayRecordMapper;
import com.yichen.mall.trade.service.RefundGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 退款网关：把交易域的退钱请求转成渠道调用，四道校验顺序固定——有支付记录、渠道已注册、金额 &gt; 0、金额不超原单。
 */
class PaymentRefundGatewayTest {

    private static final Long ORDER_ID = 9L;
    private static final String REFUND_NO = "R202612220001";

    private PayRecordMapper payRecordMapper;
    private PaymentChannel mockChannel;
    private PaymentRefundGateway gateway;

    @BeforeEach
    void setUp() {
        payRecordMapper = mock(PayRecordMapper.class);
        mockChannel = mock(PaymentChannel.class);
        when(mockChannel.getType()).thenReturn("mock");
        gateway = new PaymentRefundGateway(payRecordMapper, List.of(mockChannel));
    }

    private static PayRecord record(BigDecimal amount) {
        PayRecord record = new PayRecord();
        record.setPayNo("P202612220001");
        record.setOrderId(ORDER_ID);
        record.setChannel("mock");
        record.setAmount(amount);
        record.setStatus(1);
        return record;
    }

    @Test
    void refundDelegatesToChannelAndReturnsChannelRefundNo() {
        when(payRecordMapper.selectSuccessByOrderId(ORDER_ID)).thenReturn(record(new BigDecimal("99.00")));
        when(mockChannel.refund("P202612220001", new BigDecimal("30.00"))).thenReturn("MOCKREFUND-1");

        RefundGateway.RefundResult result = gateway.refund(ORDER_ID, REFUND_NO, new BigDecimal("30.00"));

        assertEquals("mock", result.channel());
        assertEquals("MOCKREFUND-1", result.refundNo());
        verify(mockChannel).refund("P202612220001", new BigDecimal("30.00"));
    }

    @Test
    void missingPaidRecordIsRejected() {
        when(payRecordMapper.selectSuccessByOrderId(ORDER_ID)).thenReturn(null);

        BizException e = assertThrows(BizException.class,
                () -> gateway.refund(ORDER_ID, REFUND_NO, BigDecimal.ONE));

        assertTrue(e.getMessage().contains("没有支付成功"), e.getMessage());
        verify(mockChannel, never()).refund(any(), any());
    }

    @Test
    void unknownChannelIsRejected() {
        PayRecord record = record(new BigDecimal("99.00"));
        record.setChannel("wechat");
        when(payRecordMapper.selectSuccessByOrderId(ORDER_ID)).thenReturn(record);

        BizException e = assertThrows(BizException.class,
                () -> gateway.refund(ORDER_ID, REFUND_NO, BigDecimal.ONE));

        assertTrue(e.getMessage().contains("不支持的支付渠道"), e.getMessage());
    }

    @Test
    void nonPositiveAmountIsRejected() {
        when(payRecordMapper.selectSuccessByOrderId(ORDER_ID)).thenReturn(record(new BigDecimal("99.00")));

        assertTrue(assertThrows(BizException.class,
                () -> gateway.refund(ORDER_ID, REFUND_NO, null)).getMessage().contains("必须大于 0"));
        assertTrue(assertThrows(BizException.class,
                () -> gateway.refund(ORDER_ID, REFUND_NO, BigDecimal.ZERO)).getMessage().contains("必须大于 0"));
        assertTrue(assertThrows(BizException.class,
                () -> gateway.refund(ORDER_ID, REFUND_NO, new BigDecimal("-1"))).getMessage()
                .contains("必须大于 0"));
        verify(mockChannel, never()).refund(any(), any());
    }

    @Test
    void amountAbovePaidAmountIsRejected() {
        when(payRecordMapper.selectSuccessByOrderId(ORDER_ID)).thenReturn(record(new BigDecimal("99.00")));

        BizException e = assertThrows(BizException.class,
                () -> gateway.refund(ORDER_ID, REFUND_NO, new BigDecimal("99.01")));

        assertTrue(e.getMessage().contains("超过该笔支付金额"), e.getMessage());
        verify(mockChannel, never()).refund(any(), any());
    }

    @Test
    void equalAmountIsAllowedAndNullRecordAmountSkipsCap() {
        when(payRecordMapper.selectSuccessByOrderId(ORDER_ID)).thenReturn(record(new BigDecimal("99.00")));
        when(mockChannel.refund(any(), any())).thenReturn("R1");
        gateway.refund(ORDER_ID, REFUND_NO, new BigDecimal("99.00"));

        when(payRecordMapper.selectSuccessByOrderId(ORDER_ID)).thenReturn(record(null));

        RefundGateway.RefundResult result = gateway.refund(ORDER_ID, REFUND_NO, new BigDecimal("500.00"));

        assertEquals("R1", result.refundNo());
    }

    @Test
    void channelRefusalPropagates() {
        when(payRecordMapper.selectSuccessByOrderId(ORDER_ID)).thenReturn(record(new BigDecimal("99.00")));
        when(mockChannel.refund(any(), any())).thenThrow(new BizException("该渠道暂不支持退款：mock"));

        BizException e = assertThrows(BizException.class,
                () -> gateway.refund(ORDER_ID, REFUND_NO, BigDecimal.ONE));

        assertTrue(e.getMessage().contains("暂不支持退款"), e.getMessage());
    }
}
