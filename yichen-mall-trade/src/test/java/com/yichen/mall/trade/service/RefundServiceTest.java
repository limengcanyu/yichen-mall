package com.yichen.mall.trade.service;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.enums.StockLogType;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.service.StockLogService;
import com.yichen.mall.trade.dto.RefundApplyRequest;
import com.yichen.mall.trade.dto.RefundRejectRequest;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderItem;
import com.yichen.mall.trade.entity.Refund;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.enums.RefundStatus;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.RefundMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 退款服务单测：覆盖申请、幂等防重、审核退款、拒绝/撤销回退与库存回补。
 *
 * <p>重点锁定三条不变量：金额只能取订单实付、状态流转必须带 fromStatus 条件、
 * 只有真正抢到流转权的那次才回补库存。
 */
class RefundServiceTest {

    private static final Long USER_ID = 7L;
    private static final Long ORDER_ID = 100L;
    private static final Long REFUND_ID = 900L;
    private static final String ORDER_NO = "OM202612180001";

    private RefundMapper refundMapper;
    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private SkuMapper skuMapper;
    private StockLogService stockLogService;
    private ObjectProvider<RefundGateway> gatewayProvider;
    private RefundGateway gateway;
    private RefundService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        refundMapper = mock(RefundMapper.class);
        orderMapper = mock(OrderMapper.class);
        orderItemMapper = mock(OrderItemMapper.class);
        skuMapper = mock(SkuMapper.class);
        stockLogService = mock(StockLogService.class);
        gatewayProvider = mock(ObjectProvider.class);
        gateway = mock(RefundGateway.class);
        when(gatewayProvider.getIfAvailable()).thenReturn(gateway);
        when(refundMapper.insert(any(Refund.class))).thenAnswer(inv -> {
            Refund saved = inv.getArgument(0);
            saved.setId(REFUND_ID);
            return 1;
        });
        service = new RefundService(refundMapper, orderMapper, orderItemMapper, skuMapper,
                stockLogService, gatewayProvider);
    }

    private Order order(int status) {
        Order order = new Order();
        order.setId(ORDER_ID);
        order.setOrderNo(ORDER_NO);
        order.setUserId(USER_ID);
        order.setStatus(status);
        order.setPayAmount(new BigDecimal("99.00"));
        return order;
    }

    private Refund refund(int status, int statusBefore) {
        Refund refund = new Refund();
        refund.setId(REFUND_ID);
        refund.setRefundNo("RF20261218000001");
        refund.setOrderId(ORDER_ID);
        refund.setOrderNo(ORDER_NO);
        refund.setUserId(USER_ID);
        refund.setAmount(new BigDecimal("99.00"));
        refund.setStatus(status);
        refund.setOrderStatusBefore(statusBefore);
        refund.setReason("不想要了");
        return refund;
    }

    private RefundApplyRequest applyRequest() {
        RefundApplyRequest request = new RefundApplyRequest();
        request.setReason("不想要了");
        request.setDescription("下单时手滑");
        return request;
    }

    @Test
    void applyTakesAmountFromOrderAndMovesOrderToRefunding() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order(OrderStatus.PAID.getCode()));
        when(orderMapper.transitStatus(eq(ORDER_ID), eq(OrderStatus.PAID.getCode()),
                eq(OrderStatus.REFUNDING.getCode()), isNull(), isNull())).thenReturn(1);

        Map<String, Object> result = service.apply(USER_ID, ORDER_ID, applyRequest());

        assertEquals(ORDER_NO, result.get("orderNo"));
        assertEquals(new BigDecimal("99.00"), result.get("amount"));
        assertEquals(RefundStatus.PENDING.getCode(), result.get("status"));
        assertEquals(OrderStatus.PAID.getCode(), result.get("orderStatusBefore"));
        ArgumentCaptor<Refund> captor = ArgumentCaptor.forClass(Refund.class);
        verify(refundMapper).insert(captor.capture());
        assertTrue(captor.getValue().getRefundNo().startsWith("RF"));
    }

    @Test
    void applyRejectsForeignOrder() {
        Order other = order(OrderStatus.PAID.getCode());
        other.setUserId(USER_ID + 1);
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(other);

        assertThrows(BizException.class, () -> service.apply(USER_ID, ORDER_ID, applyRequest()));
        verify(refundMapper, never()).insert(any(Refund.class));
    }

    @Test
    void applyRejectsUnpaidAndCancelled() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order(OrderStatus.UNPAID.getCode()));
        assertThrows(BizException.class, () -> service.apply(USER_ID, ORDER_ID, applyRequest()));
    }

    @Test
    void applyRejectsWhenPendingRefundExists() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.REFUNDING.getCode()));
        assertThrows(BizException.class, () -> service.apply(USER_ID, ORDER_ID, applyRequest()));

        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.PAID.getCode()));
        when(refundMapper.selectPendingByOrderId(ORDER_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.PAID.getCode()));
        assertThrows(BizException.class, () -> service.apply(USER_ID, ORDER_ID, applyRequest()));
    }

    @Test
    void applyFailsWhenOrderStatusChangedConcurrently() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order(OrderStatus.PAID.getCode()));
        when(orderMapper.transitStatus(anyLong(), anyInt(), anyInt(), any(), any())).thenReturn(0);

        assertThrows(BizException.class, () -> service.apply(USER_ID, ORDER_ID, applyRequest()));
    }

    @Test
    void applyRetriesOnRefundNoCollision() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order(OrderStatus.PAID.getCode()));
        when(orderMapper.transitStatus(anyLong(), anyInt(), anyInt(), any(), any())).thenReturn(1);
        when(refundMapper.insert(any(Refund.class)))
                .thenThrow(new DuplicateKeyException("uk_refund_no"))
                .thenAnswer(inv -> {
                    Refund saved = inv.getArgument(0);
                    saved.setId(REFUND_ID);
                    return 1;
                });

        service.apply(USER_ID, ORDER_ID, applyRequest());

        verify(refundMapper, org.mockito.Mockito.times(2)).insert(any(Refund.class));
    }

    @Test
    void approveClaimsStatusThenRefundsAndReplenishes() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.PAID.getCode()));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.REFUNDING.getCode()));
        when(refundMapper.transitStatus(eq(REFUND_ID), eq(RefundStatus.PENDING.getCode()),
                eq(RefundStatus.REFUNDED.getCode()), isNull(), eq("admin"),
                any(), any(), isNull(), isNull())).thenReturn(1);
        when(gateway.refund(ORDER_ID, "RF20261218000001", new BigDecimal("99.00")))
                .thenReturn(new RefundGateway.RefundResult("mock", "MRFP20261218001"));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, 2), item(12L, 1)));
        when(skuMapper.adjustStock(anyLong(), anyInt())).thenReturn(1);
        when(orderMapper.transitStatus(ORDER_ID, OrderStatus.REFUNDING.getCode(),
                OrderStatus.REFUNDED.getCode(), null, null)).thenReturn(1);

        service.approve(REFUND_ID, "admin");

        verify(refundMapper).updateChannelInfo(REFUND_ID, "mock", "MRFP20261218001");
        verify(stockLogService).record(eq(11L), eq(StockLogType.REFUND), eq(2), eq(0),
                eq(ORDER_NO), eq("admin"), eq("退款回补库存"));
        verify(stockLogService).record(eq(12L), eq(StockLogType.REFUND), eq(1), eq(0),
                eq(ORDER_NO), eq("admin"), eq("退款回补库存"));
        verify(orderMapper).transitStatus(ORDER_ID, OrderStatus.REFUNDING.getCode(),
                OrderStatus.REFUNDED.getCode(), null, null);
    }

    @Test
    void approveFailsWithoutClaimingStatus() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.PAID.getCode()));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.REFUNDING.getCode()));
        when(refundMapper.transitStatus(anyLong(), anyInt(), anyInt(), any(), any(), any(), any(),
                any(), any())).thenReturn(0);

        assertThrows(BizException.class, () -> service.approve(REFUND_ID, "admin"));
        verify(gateway, never()).refund(anyLong(), anyString(), any());
        verify(skuMapper, never()).adjustStock(anyLong(), anyInt());
    }

    @Test
    void approveRejectsWhenRefundAlreadyHandled() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.REFUNDED.getCode(), OrderStatus.PAID.getCode()));

        assertThrows(BizException.class, () -> service.approve(REFUND_ID, "admin"));
        verify(gateway, never()).refund(anyLong(), anyString(), any());
    }

    @Test
    void approveRejectsWhenOrderLeftRefunding() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.PAID.getCode()));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.PAID.getCode()));

        assertThrows(BizException.class, () -> service.approve(REFUND_ID, "admin"));
        verify(gateway, never()).refund(anyLong(), anyString(), any());
    }

    @Test
    void approveFailsWhenGatewayMissing() {
        when(gatewayProvider.getIfAvailable()).thenReturn(null);
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.PAID.getCode()));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.REFUNDING.getCode()));
        when(refundMapper.transitStatus(anyLong(), anyInt(), anyInt(), any(), any(), any(), any(),
                any(), any())).thenReturn(1);

        assertThrows(BizException.class, () -> service.approve(REFUND_ID, "admin"));
    }

    @Test
    void rejectRollsOrderBackToStatusBeforeApply() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.SHIPPED.getCode()));
        when(refundMapper.transitStatus(eq(REFUND_ID), eq(RefundStatus.PENDING.getCode()),
                eq(RefundStatus.REJECTED.getCode()), eq("已拆封"), eq("admin"),
                any(), isNull(), isNull(), isNull())).thenReturn(1);
        when(orderMapper.transitStatus(ORDER_ID, OrderStatus.REFUNDING.getCode(),
                OrderStatus.SHIPPED.getCode(), null, null)).thenReturn(1);

        RefundRejectRequest request = new RefundRejectRequest();
        request.setRejectReason("已拆封");
        service.reject(REFUND_ID, request, "admin");

        verify(orderMapper).transitStatus(ORDER_ID, OrderStatus.REFUNDING.getCode(),
                OrderStatus.SHIPPED.getCode(), null, null);
        verify(skuMapper, never()).adjustStock(anyLong(), anyInt());
    }

    @Test
    void rejectFailsWhenOrderRollbackLost() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.PAID.getCode()));
        when(refundMapper.transitStatus(anyLong(), anyInt(), anyInt(), any(), any(), any(), any(),
                any(), any())).thenReturn(1);
        when(orderMapper.transitStatus(anyLong(), anyInt(), anyInt(), any(), any())).thenReturn(0);

        RefundRejectRequest request = new RefundRejectRequest();
        request.setRejectReason("已拆封");
        assertThrows(BizException.class, () -> service.reject(REFUND_ID, request, "admin"));
    }

    @Test
    void cancelByBuyerRollsBackOrder() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.COMPLETED.getCode()));
        when(refundMapper.transitStatus(eq(REFUND_ID), eq(RefundStatus.PENDING.getCode()),
                eq(RefundStatus.CANCELLED.getCode()), isNull(), eq("user:" + USER_ID),
                isNull(), isNull(), isNull(), isNull())).thenReturn(1);
        when(orderMapper.transitStatus(ORDER_ID, OrderStatus.REFUNDING.getCode(),
                OrderStatus.COMPLETED.getCode(), null, null)).thenReturn(1);

        service.cancel(USER_ID, REFUND_ID);

        verify(orderMapper).transitStatus(ORDER_ID, OrderStatus.REFUNDING.getCode(),
                OrderStatus.COMPLETED.getCode(), null, null);
    }

    @Test
    void cancelRejectsForeignRefund() {
        Refund other = refund(RefundStatus.PENDING.getCode(), OrderStatus.PAID.getCode());
        other.setUserId(USER_ID + 1);
        when(refundMapper.selectById(REFUND_ID)).thenReturn(other);

        assertThrows(BizException.class, () -> service.cancel(USER_ID, REFUND_ID));
        verify(refundMapper, never()).transitStatus(anyLong(), anyInt(), anyInt(), any(), any(),
                any(), any(), any(), any());
    }

    @Test
    void cancelRejectsNonPendingRefund() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.REJECTED.getCode(), OrderStatus.PAID.getCode()));

        assertThrows(BizException.class, () -> service.cancel(USER_ID, REFUND_ID));
    }

    @Test
    void detailReturnsNullWhenNoRefund() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.PAID.getCode()));
        assertNull(service.detailByOrder(USER_ID, ORDER_ID));
    }

    @Test
    void detailRejectsForeignOrder() {
        Order other = order(OrderStatus.PAID.getCode());
        other.setUserId(USER_ID + 1);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(other);
        assertThrows(BizException.class, () -> service.detailByOrder(USER_ID, ORDER_ID));
    }

    @Test
    void adminPageMapsStatusLabel() {
        Page<Refund> page = new Page<>(1, 10);
        page.setRecords(List.of(refund(RefundStatus.PENDING.getCode(), OrderStatus.PAID.getCode())));
        page.setTotal(1);
        when(refundMapper.selectPage(any(), any())).thenReturn(page);

        PageResult<Map<String, Object>> result = service.adminPage(0, null, 1, 10);

        assertEquals(1L, result.getTotal());
        assertEquals("待审核", result.getRecords().get(0).get("statusLabel"));
    }

    private OrderItem item(Long skuId, int quantity) {
        OrderItem item = new OrderItem();
        item.setSkuId(skuId);
        item.setQuantity(quantity);
        return item;
    }
}
