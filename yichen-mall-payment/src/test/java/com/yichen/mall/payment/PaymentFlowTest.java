package com.yichen.mall.payment;

import com.yichen.mall.framework.notice.service.NoticeService;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.channel.PaymentChannel;
import com.yichen.mall.payment.entity.PayRecord;
import com.yichen.mall.payment.enums.PayRecordStatus;
import com.yichen.mall.payment.mapper.PayRecordMapper;
import com.yichen.mall.payment.service.NotifyReplayGuard;
import com.yichen.mall.payment.service.PaymentService;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.trade.entity.Order;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 支付单创建与查询：归属校验、状态校验、待支付单复用、支付单号格式。
 */
class PaymentFlowTest {

    private static final Long OWNER_ID = 7L;
    private static final Long ORDER_ID = 100L;

    private PayRecordMapper payRecordMapper;
    private OrderMapper orderMapper;
    private NoticeService noticeService = mock(NoticeService.class);
    private PaymentService service;

    @BeforeEach
    void setUp() {
        payRecordMapper = mock(PayRecordMapper.class);
        orderMapper = mock(OrderMapper.class);
        service = new PaymentService(payRecordMapper, orderMapper,
                mock(OrderItemMapper.class), mock(SkuMapper.class),
                mock(com.yichen.mall.product.mapper.SpuMapper.class),
                mock(com.yichen.mall.product.service.StockLogService.class),
                mock(com.yichen.mall.trade.service.PointService.class),
                new NotifyReplayGuard(null), List.of(new MockChannel()), null, noticeService);
    }

    @Test
    void createPaymentInsertsPendingRecordAndReturnsPayParams() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.UNPAID.getCode(), OWNER_ID));
        when(payRecordMapper.selectOne(any())).thenReturn(null);

        Map<String, Object> result = service.createPayment(OWNER_ID, ORDER_ID, "mock");

        ArgumentCaptor<PayRecord> captor = ArgumentCaptor.forClass(PayRecord.class);
        verify(payRecordMapper).insert(captor.capture());
        PayRecord saved = captor.getValue();
        assertTrue(saved.getPayNo().startsWith("P"));
        assertEquals(19, saved.getPayNo().length());
        assertEquals(ORDER_ID, saved.getOrderId());
        assertEquals(OWNER_ID, saved.getUserId());
        assertEquals("mock", saved.getChannel());
        assertEquals(PayRecordStatus.PENDING.getCode(), saved.getStatus());
        assertEquals(0L, saved.getTenantId());

        assertEquals(saved.getPayNo(), result.get("payNo"));
        assertEquals(ORDER_ID, result.get("orderId"));
        assertNotNull(result.get("payParams"));
    }

    @Test
    void createPaymentReusesPendingRecord() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.UNPAID.getCode(), OWNER_ID));
        PayRecord pending = record(OWNER_ID);
        when(payRecordMapper.selectOne(any())).thenReturn(pending);

        Map<String, Object> result = service.createPayment(OWNER_ID, ORDER_ID, "mock");

        verify(payRecordMapper, never()).insert(any(PayRecord.class));
        assertEquals(pending.getPayNo(), result.get("payNo"));
    }

    @Test
    void createPaymentRejectsNonUnpaidOrder() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.PAID.getCode(), OWNER_ID));

        BizException ex = assertThrows(BizException.class,
                () -> service.createPayment(OWNER_ID, ORDER_ID, "mock"));

        assertTrue(ex.getMessage().contains("不允许支付"));
        verify(payRecordMapper, never()).insert(any(PayRecord.class));
    }

    @Test
    void createPaymentRejectsForeignOrder() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.UNPAID.getCode(), 999L));

        BizException ex = assertThrows(BizException.class,
                () -> service.createPayment(OWNER_ID, ORDER_ID, "mock"));

        assertEquals("订单不存在", ex.getMessage());
        verifyNoInteractions(payRecordMapper);
    }

    @Test
    void createPaymentRejectsUnknownChannel() {
        BizException ex = assertThrows(BizException.class,
                () -> service.createPayment(OWNER_ID, ORDER_ID, "unionpay"));

        assertTrue(ex.getMessage().contains("不支持的支付渠道"));
        verifyNoInteractions(orderMapper);
    }

    @Test
    void getByPayNoReturnsOwnRecord() {
        when(payRecordMapper.selectOne(any())).thenReturn(record(OWNER_ID));

        Map<String, Object> result = service.getByPayNo(OWNER_ID, "P202612121200000001");

        assertEquals("P202612121200000001", result.get("payNo"));
        assertEquals(new BigDecimal("10.00"), result.get("amount"));
    }

    @Test
    void getByPayNoRejectsOtherUser() {
        when(payRecordMapper.selectOne(any())).thenReturn(record(999L));

        BizException ex = assertThrows(BizException.class,
                () -> service.getByPayNo(OWNER_ID, "P202612121200000001"));

        assertEquals("支付单不存在", ex.getMessage());
    }

    @Test
    void getByPayNoRejectsMissingRecord() {
        when(payRecordMapper.selectOne(any())).thenReturn(null);

        BizException ex = assertThrows(BizException.class,
                () -> service.getByPayNo(OWNER_ID, "P404"));

        assertEquals("支付单不存在", ex.getMessage());
    }

    @Test
    void payNoStaysUniqueWhenManyCreatedInSameSecond() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.UNPAID.getCode(), OWNER_ID));
        when(payRecordMapper.selectOne(any())).thenReturn(null);
        ArgumentCaptor<PayRecord> captor = ArgumentCaptor.forClass(PayRecord.class);

        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < 300; i++) {
            service.createPayment(OWNER_ID, ORDER_ID, "mock");
        }

        verify(payRecordMapper, org.mockito.Mockito.times(300)).insert(captor.capture());
        for (PayRecord saved : captor.getAllValues()) {
            assertEquals(19, saved.getPayNo().length());
            assertTrue(seen.add(saved.getPayNo()), "同一秒内生成重复支付单号：" + saved.getPayNo());
        }
    }

    @Test
    void duplicatePayNoIsRetriedWithFreshNumber() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.UNPAID.getCode(), OWNER_ID));
        when(payRecordMapper.selectOne(any())).thenReturn(null);
        // 单号是在同一个 PayRecord 实例上被改写的，所以按调用时刻快照取值，不能只存引用
        java.util.List<String> attempted = new java.util.ArrayList<>();
        when(payRecordMapper.insert(any(PayRecord.class))).thenAnswer(inv -> {
            attempted.add(((PayRecord) inv.getArgument(0)).getPayNo());
            if (attempted.size() == 1) {
                throw new org.springframework.dao.DuplicateKeyException(
                        "Duplicate entry 'P202612121200000001' for key 'oms_pay_record.uk_pay_no'");
            }
            return 1;
        });

        Map<String, Object> result = service.createPayment(OWNER_ID, ORDER_ID, "mock");

        assertEquals(2, attempted.size(), "撞号应重试一次就成功：" + attempted);
        assertTrue(!attempted.get(0).equals(attempted.get(1)),
                "撞号重试必须换号，实际两次都是 " + attempted.get(0));
        assertEquals(attempted.get(1), result.get("payNo"));
    }

    @Test
    void duplicatePayNoRetryGivesUpAfterLimit() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.UNPAID.getCode(), OWNER_ID));
        when(payRecordMapper.selectOne(any())).thenReturn(null);
        when(payRecordMapper.insert(any(PayRecord.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException(
                        "Duplicate entry 'P202612121200000001' for key 'oms_pay_record.uk_pay_no'"));

        org.springframework.dao.DuplicateKeyException ex = assertThrows(
                org.springframework.dao.DuplicateKeyException.class,
                () -> service.createPayment(OWNER_ID, ORDER_ID, "mock"));
        assertTrue(ex.getMessage().contains("uk_pay_no"));
        verify(payRecordMapper, org.mockito.Mockito.times(5)).insert(any(PayRecord.class));
    }

    @Test
    void otherDuplicateKeyIsNotRetried() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.UNPAID.getCode(), OWNER_ID));
        when(payRecordMapper.selectOne(any())).thenReturn(null);
        when(payRecordMapper.insert(any(PayRecord.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException(
                        "Duplicate entry 'x' for key 'oms_pay_record.uk_other'"));

        assertThrows(org.springframework.dao.DuplicateKeyException.class,
                () -> service.createPayment(OWNER_ID, ORDER_ID, "mock"));
        verify(payRecordMapper, org.mockito.Mockito.times(1)).insert(any(PayRecord.class));
    }

    private Order order(int status, Long userId) {
        Order order = new Order();
        order.setId(ORDER_ID);
        order.setOrderNo("Y202612121200000001");
        order.setUserId(userId);
        order.setStatus(status);
        order.setPayAmount(new BigDecimal("10.00"));
        return order;
    }

    private PayRecord record(Long userId) {
        PayRecord record = new PayRecord();
        record.setId(1L);
        record.setPayNo("P202612121200000001");
        record.setOrderId(ORDER_ID);
        record.setOrderNo("Y202612121200000001");
        record.setUserId(userId);
        record.setChannel("mock");
        record.setAmount(new BigDecimal("10.00"));
        record.setStatus(PayRecordStatus.PENDING.getCode());
        return record;
    }

    /** 最小可用渠道实现：不参与验签，仅返回固定预下单参数。 */
    private static class MockChannel implements PaymentChannel {
        @Override
        public String getType() {
            return "mock";
        }

        @Override
        public Map<String, Object> prepay(PayRecord payRecord) {
            return Map.of("payNo", payRecord.getPayNo(), "source", "test");
        }

        @Override
        public String parseNotify(String callbackBody) {
            return "P202612121200000001";
        }
    }
}
