package com.yichen.mall.payment;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.channel.MockPaymentChannel;
import com.yichen.mall.payment.channel.PaymentChannel;
import com.yichen.mall.payment.entity.PayRecord;
import com.yichen.mall.payment.enums.PayRecordStatus;
import com.yichen.mall.payment.mapper.PayRecordMapper;
import com.yichen.mall.payment.service.PaymentService;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 支付确认幂等单测。
 *
 * <p>并发串行化由数据库行锁（{@code SELECT ... FOR UPDATE}）保证，
 * 属于集成行为；这里锁定「确认路径的业务分支」不被改写：已成功必须直接返回、
 * 不得重复驱动订单状态机，订单取消必须关闭支付单。
 */
class PaymentConfirmTest {

    private static final String PAY_NO = "P202612121200000001";

    private PayRecordMapper payRecordMapper;
    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private PaymentService service;

    @BeforeEach
    void setUp() {
        payRecordMapper = mock(PayRecordMapper.class);
        orderMapper = mock(OrderMapper.class);
        orderItemMapper = mock(OrderItemMapper.class);
        SkuMapper skuMapper = mock(SkuMapper.class);
        List<PaymentChannel> channels = List.of(new MockPaymentChannel());
        service = new PaymentService(payRecordMapper, orderMapper, orderItemMapper, skuMapper, channels);
    }

    private PayRecord record(int status) {
        PayRecord r = new PayRecord();
        r.setId(1L);
        r.setPayNo(PAY_NO);
        r.setOrderId(100L);
        r.setOrderNo("O202612121200000001");
        r.setUserId(9L);
        r.setChannel("mock");
        r.setAmount(new BigDecimal("10.00"));
        r.setStatus(status);
        return r;
    }

    private Order order(int status) {
        Order o = new Order();
        o.setId(100L);
        o.setStatus(status);
        o.setPayAmount(new BigDecimal("10.00"));
        return o;
    }

    @Test
    void confirmAlreadySuccessIsIdempotent() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.SUCCESS.getCode()));

        Map<String, Object> result = service.confirm(PAY_NO, "{}");

        assertEquals(PayRecordStatus.SUCCESS.getCode(), result.get("status"));
        verify(payRecordMapper).selectForUpdate(PAY_NO);
        // 已成功：不得再次更新支付单，也不得查订单/驱动状态机
        verify(payRecordMapper, never()).updateById(any(PayRecord.class));
        verify(orderMapper, never()).selectById(any());
    }

    @Test
    void confirmPendingMarksOrderPaid() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.PENDING.getCode()));
        when(orderMapper.selectById(100L)).thenReturn(order(OrderStatus.UNPAID.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> result = service.confirm(PAY_NO, "{}");

        assertEquals(PayRecordStatus.SUCCESS.getCode(), result.get("status"));
        verify(payRecordMapper).updateById(argThat((PayRecord p) ->
                p.getStatus() == PayRecordStatus.SUCCESS.getCode() && p.getPayTime() != null));
        verify(orderMapper).updateById(argThat((Order o) -> o.getStatus() == OrderStatus.PAID.getCode()));
    }

    @Test
    void confirmCancelledOrderClosesRecord() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.PENDING.getCode()));
        when(orderMapper.selectById(100L)).thenReturn(order(OrderStatus.CANCELLED.getCode()));

        assertThrows(BizException.class, () -> service.confirm(PAY_NO, "{}"));

        verify(payRecordMapper).updateById(argThat((PayRecord p) ->
                p.getStatus() == PayRecordStatus.CLOSED.getCode()));
        verify(orderMapper, never()).updateById(any(Order.class));
    }
}
