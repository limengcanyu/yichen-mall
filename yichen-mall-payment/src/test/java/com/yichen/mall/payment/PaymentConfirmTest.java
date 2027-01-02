package com.yichen.mall.payment;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.notice.NoticeMessage;
import com.yichen.mall.framework.notice.NoticeTypes;
import com.yichen.mall.framework.notice.service.NoticeService;
import com.yichen.mall.payment.channel.MockPaymentChannel;
import com.yichen.mall.payment.channel.PaymentChannel;
import com.yichen.mall.payment.channel.PaymentNotify;
import com.yichen.mall.payment.config.MockPaymentProperties;
import com.yichen.mall.payment.entity.PayRecord;
import com.yichen.mall.payment.enums.PayRecordStatus;
import com.yichen.mall.payment.mapper.PayRecordMapper;
import com.yichen.mall.payment.service.NotifyReplayGuard;
import com.yichen.mall.payment.service.PaymentService;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderItem;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 支付确认单测：覆盖幂等、订单取消、用户越权拒绝与渠道回调隔离。
 *
 * <p>并发串行化由数据库行锁（{@code SELECT ... FOR UPDATE}）保证，
 * 属于集成行为；这里锁定「确认路径的业务分支」不被改写。
 */
class PaymentConfirmTest {

    private static final String PAY_NO = "P202612121200000001";
    private static final Long OWNER_ID = 9L;

    private PayRecordMapper payRecordMapper;
    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private SkuMapper skuMapper;
    private com.yichen.mall.product.mapper.SpuMapper spuMapper;
    private com.yichen.mall.product.service.StockLogService stockLogService;
    private com.yichen.mall.trade.service.PointService pointService;
    private NoticeService noticeService = mock(NoticeService.class);
    private PaymentService service;

    @BeforeEach
    void setUp() {
        payRecordMapper = mock(PayRecordMapper.class);
        orderMapper = mock(OrderMapper.class);
        orderItemMapper = mock(OrderItemMapper.class);
        skuMapper = mock(SkuMapper.class);
        spuMapper = mock(com.yichen.mall.product.mapper.SpuMapper.class);
        stockLogService = mock(com.yichen.mall.product.service.StockLogService.class);
        pointService = mock(com.yichen.mall.trade.service.PointService.class);
        // 这里只测确认流程分支，关闭 MOCK 验签以免干扰；验签由 MockPaymentChannelTest 单独覆盖
        MockPaymentProperties properties = new MockPaymentProperties();
        properties.setVerifySign(false);
        List<PaymentChannel> channels = List.of(new MockPaymentChannel(properties), new StubAlipayChannel());
        // 条件更新默认成功；个别用例覆盖为 0 行，验证幂等兜底分支
        when(payRecordMapper.markSuccess(anyLong(), any(), anyString())).thenReturn(1);
        service = new PaymentService(payRecordMapper, orderMapper, orderItemMapper, skuMapper,
                spuMapper, stockLogService, pointService, new NotifyReplayGuard(null), channels, null,
                noticeService);
    }

    /** 仅用于验证「回调渠道与支付单渠道不一致」分支，不实现真实支付。 */
    private static class StubAlipayChannel implements PaymentChannel {
        @Override
        public String getType() {
            return "alipay";
        }

        @Override
        public Map<String, Object> prepay(PayRecord payRecord) {
            return Map.of();
        }

        @Override
        public String parseNotify(String callbackBody) {
            return PAY_NO;
        }
    }

    private PayRecord record(int status) {
        PayRecord r = new PayRecord();
        r.setId(1L);
        r.setPayNo(PAY_NO);
        r.setOrderId(100L);
        r.setOrderNo("O202612121200000001");
        r.setUserId(OWNER_ID);
        r.setChannel("mock");
        r.setAmount(new BigDecimal("10.00"));
        r.setStatus(status);
        return r;
    }

    private Order order(int status) {
        Order o = new Order();
        o.setId(100L);
        o.setOrderNo("O202612121200000001");
        o.setStatus(status);
        o.setPayAmount(new BigDecimal("10.00"));
        return o;
    }

    private OrderItem item(Long skuId, int quantity) {
        OrderItem item = new OrderItem();
        item.setSkuId(skuId);
        item.setQuantity(quantity);
        return item;
    }

    @Test
    void confirmAlreadySuccessIsIdempotent() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.SUCCESS.getCode()));

        Map<String, Object> result = service.confirmByUser(OWNER_ID, PAY_NO, "{}");

        assertEquals(PayRecordStatus.SUCCESS.getCode(), result.get("status"));
        verify(payRecordMapper).selectForUpdate(PAY_NO);
        // 已成功：不得再次更新支付单，也不得查订单/驱动状态机
        verify(payRecordMapper, never()).markSuccess(anyLong(), any(), anyString());
        verify(orderMapper, never()).selectById(any());
    }

    @Test
    void confirmPendingMarksOrderPaid() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.PENDING.getCode()));
        when(orderMapper.selectById(100L)).thenReturn(order(OrderStatus.UNPAID.getCode()));
        when(orderMapper.transitStatus(eq(100L), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.PAID.getCode()), any(), isNull())).thenReturn(1);
        when(orderItemMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> result = service.confirmByUser(OWNER_ID, PAY_NO, "{}");

        assertEquals(PayRecordStatus.SUCCESS.getCode(), result.get("status"));
        // 订单状态必须走条件更新（带 fromStatus），不能再整行 updateById 覆盖
        verify(orderMapper).transitStatus(eq(100L), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.PAID.getCode()), any(), isNull());
        verify(orderMapper, never()).updateById(any(Order.class));
        verify(payRecordMapper).markSuccess(eq(1L), any(), anyString());
        // M93：付款成功给买家发一条站内通知（旁路，模板自己丢游客）
        ArgumentCaptor<NoticeMessage> notice = ArgumentCaptor.forClass(NoticeMessage.class);
        verify(noticeService, times(1)).publish(notice.capture());
        assertEquals(NoticeTypes.ORDER_PAID, notice.getValue().type());
        assertEquals("O202612121200000001", notice.getValue().bizNo());
    }

    @Test
    void confirmRecordsPayStockLogAndAggregatesSoldCountBySpu() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.PENDING.getCode()));
        when(orderMapper.selectById(100L)).thenReturn(order(OrderStatus.UNPAID.getCode()));
        when(orderMapper.transitStatus(eq(100L), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.PAID.getCode()), any(), isNull())).thenReturn(1);
        OrderItem a = item(11L, 2);
        a.setSpuId(200L);
        OrderItem b = item(12L, 1);
        b.setSpuId(200L);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(a, b));
        when(skuMapper.confirmDeduct(anyLong(), anyInt())).thenReturn(1);

        service.confirmByUser(OWNER_ID, PAY_NO, "{}");

        verify(stockLogService, times(2)).record(anyLong(),
                eq(com.yichen.mall.product.enums.StockLogType.PAY), eq(0), anyInt(),
                eq("O202612121200000001"), startsWith("pay:"), anyString());
        // 同一 SPU 的两条明细合并成一次累加：销量 2 + 1 = 3
        verify(spuMapper).incrementSoldCount(200L, 3);
    }

    @Test
    void confirmLosesRaceToTimeoutCancelClosesRecord() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.PENDING.getCode()));
        when(orderMapper.selectById(100L)).thenReturn(order(OrderStatus.UNPAID.getCode()));
        // 读到的还是待支付，但落库前超时任务已把订单取消 → 条件更新受影响 0 行
        when(orderMapper.transitStatus(eq(100L), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.PAID.getCode()), any(), isNull())).thenReturn(0);

        assertThrows(BizException.class, () -> service.confirmByUser(OWNER_ID, PAY_NO, "{}"));

        verify(payRecordMapper).markClosed(eq(1L), anyString());
        verify(payRecordMapper, never()).markSuccess(anyLong(), any(), anyString());
        verify(skuMapper, never()).confirmDeduct(anyLong(), anyInt());
    }

    @Test
    void confirmFailsWhenLockedStockLost() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.PENDING.getCode()));
        when(orderMapper.selectById(100L)).thenReturn(order(OrderStatus.UNPAID.getCode()));
        when(orderMapper.transitStatus(eq(100L), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.PAID.getCode()), any(), isNull())).thenReturn(1);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, 2)));
        when(skuMapper.confirmDeduct(11L, 2)).thenReturn(0);

        // 非业务异常 → 事务回滚，避免「钱收了、库存没扣」
        assertThrows(IllegalStateException.class,
                () -> service.confirmByUser(OWNER_ID, PAY_NO, "{}"));
    }

    @Test
    void confirmByOtherUserIsRejected() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.PENDING.getCode()));

        assertThrows(BizException.class, () -> service.confirmByUser(10L, PAY_NO, "{}"));

        verify(payRecordMapper, never()).markSuccess(anyLong(), any(), anyString());
        verify(orderMapper, never()).selectById(any());
    }

    @Test
    void confirmCancelledOrderClosesRecord() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.PENDING.getCode()));
        when(orderMapper.selectById(100L)).thenReturn(order(OrderStatus.CANCELLED.getCode()));

        assertThrows(BizException.class, () -> service.confirmByUser(OWNER_ID, PAY_NO, "{}"));

        verify(payRecordMapper).markClosed(eq(1L), anyString());
        verify(orderMapper, never()).updateById(any(Order.class));
    }

    @Test
    void notifyFromWrongChannelIsRejected() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.PENDING.getCode()));

        assertThrows(BizException.class,
                () -> service.handleNotify("alipay", "{\"payNo\":\"" + PAY_NO + "\"}"));

        verify(payRecordMapper, never()).markSuccess(anyLong(), any(), anyString());
        verify(orderMapper, never()).selectById(any());
    }

    @Test
    void notifyFromMatchingChannelConfirms() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.PENDING.getCode()));
        when(orderMapper.selectById(100L)).thenReturn(order(OrderStatus.UNPAID.getCode()));
        when(orderMapper.transitStatus(eq(100L), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.PAID.getCode()), any(), isNull())).thenReturn(1);
        when(orderItemMapper.selectList(any())).thenReturn(List.of());

        String result = service.handleNotify("mock", "{\"payNo\":\"" + PAY_NO + "\"}");

        assertEquals("success", result);
        verify(orderMapper).transitStatus(eq(100L), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.PAID.getCode()), any(), isNull());
        verify(payRecordMapper).markSuccess(eq(1L), any(), anyString());
    }

    /** 可构造任意回调载荷的渠道桩，用于测金额一致性与去重分支。 */
    private static class StubNotifyChannel implements PaymentChannel {
        private final String type;
        private final PaymentNotify payload;

        StubNotifyChannel(String type, PaymentNotify payload) {
            this.type = type;
            this.payload = payload;
        }

        @Override
        public String getType() {
            return type;
        }

        @Override
        public Map<String, Object> prepay(PayRecord payRecord) {
            return Map.of();
        }

        @Override
        public String parseNotify(String callbackBody) {
            return payload.payNo();
        }

        @Override
        public PaymentNotify parseNotifyDetail(String callbackBody) {
            return payload;
        }
    }

    private PaymentService serviceWith(PaymentChannel channel, NotifyReplayGuard guard) {
        return new PaymentService(payRecordMapper, orderMapper, orderItemMapper, skuMapper,
                spuMapper, stockLogService, pointService, guard, List.of(channel), null, noticeService);
    }

    @Test
    void notifyAmountMismatchIsRejected() {
        PaymentService svc = serviceWith(new StubNotifyChannel("mock",
                new PaymentNotify(PAY_NO, new BigDecimal("0.01"), 1L, "nonce-1")),
                new NotifyReplayGuard(null));
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.PENDING.getCode()));

        BizException e = assertThrows(BizException.class, () -> svc.handleNotify("mock", "{}"));

        assertTrue(e.getMessage().contains("金额"));
        verify(orderMapper, never()).transitStatus(anyLong(), anyInt(), anyInt(), any(), any());
        verify(payRecordMapper, never()).markSuccess(anyLong(), any(), anyString());
    }

    @Test
    void notifyWithReplayedNonceIsRejected() {
        NotifyReplayGuard guard = mock(NotifyReplayGuard.class);
        when(guard.firstSeen("mock", "nonce-1")).thenReturn(false);
        PaymentService svc = serviceWith(new StubNotifyChannel("mock",
                new PaymentNotify(PAY_NO, new BigDecimal("10.00"), 1L, "nonce-1")), guard);
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.PENDING.getCode()));

        BizException e = assertThrows(BizException.class, () -> svc.handleNotify("mock", "{}"));

        assertTrue(e.getMessage().contains("重复"));
        verify(orderMapper, never()).selectById(any());
    }

    @Test
    void notifyForAlreadyPaidRecordReturnsSuccessIdempotently() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.SUCCESS.getCode()));

        String result = service.handleNotify("mock", "{\"payNo\":\"" + PAY_NO + "\"}");

        assertEquals("success", result);
        verify(orderMapper, never()).transitStatus(anyLong(), anyInt(), anyInt(), any(), any());
        verify(payRecordMapper, never()).markSuccess(anyLong(), any(), anyString());
        // 回调重放走幂等分支，不该再发第二条「支付成功」
        verify(noticeService, never()).publish(any());
    }

    @Test
    void markSuccessRaceFallsBackToIdempotentResult() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.PENDING.getCode()));
        when(orderMapper.selectById(100L)).thenReturn(order(OrderStatus.UNPAID.getCode()));
        when(orderMapper.transitStatus(eq(100L), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.PAID.getCode()), any(), isNull())).thenReturn(1);
        // 条件更新 0 行：支付单已被并发推进到成功
        when(payRecordMapper.markSuccess(anyLong(), any(), anyString())).thenReturn(0);
        when(payRecordMapper.selectById(1L)).thenReturn(record(PayRecordStatus.SUCCESS.getCode()));

        Map<String, Object> result = service.confirmByUser(OWNER_ID, PAY_NO, "{}");

        assertEquals(PayRecordStatus.SUCCESS.getCode(), result.get("status"));
        // 幂等返回：不重复扣库存、不重复结算积分
        verify(skuMapper, never()).confirmDeduct(anyLong(), anyInt());
        verify(pointService, never()).settle(any(Order.class));
    }

    @Test
    void markSuccessRaceWithNonSuccessRecordFailsLoudly() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.PENDING.getCode()));
        when(orderMapper.selectById(100L)).thenReturn(order(OrderStatus.UNPAID.getCode()));
        when(orderMapper.transitStatus(eq(100L), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.PAID.getCode()), any(), isNull())).thenReturn(1);
        when(payRecordMapper.markSuccess(anyLong(), any(), anyString())).thenReturn(0);
        // 支付单既非成功也非待支付：数据不一致，抛非业务异常让事务回滚（订单状态一并回退）
        when(payRecordMapper.selectById(1L)).thenReturn(record(PayRecordStatus.CLOSED.getCode()));

        assertThrows(IllegalStateException.class,
                () -> service.confirmByUser(OWNER_ID, PAY_NO, "{}"));
        verify(skuMapper, never()).confirmDeduct(anyLong(), anyInt());
    }

    @Test
    void markClosedOnTerminalRecordIsIdempotent() {
        when(payRecordMapper.selectForUpdate(PAY_NO))
                .thenReturn(record(PayRecordStatus.PENDING.getCode()));
        when(orderMapper.selectById(100L)).thenReturn(order(OrderStatus.CANCELLED.getCode()));
        // 支付单已是终态：条件更新 0 行，仍按原逻辑抛业务异常，不因 0 行再炸一次
        when(payRecordMapper.markClosed(anyLong(), anyString())).thenReturn(0);

        assertThrows(BizException.class, () -> service.confirmByUser(OWNER_ID, PAY_NO, "{}"));

        verify(payRecordMapper).markClosed(eq(1L), anyString());
    }
}
