package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.enums.StockLogType;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.framework.notice.NoticeMessage;
import com.yichen.mall.framework.notice.NoticeTypes;
import com.yichen.mall.framework.notice.service.NoticeService;
import com.yichen.mall.product.service.StockLogService;
import com.yichen.mall.trade.dto.AfterSaleApplyRequest;
import com.yichen.mall.trade.dto.RefundApplyRequest;
import com.yichen.mall.trade.dto.RefundItemRequest;
import com.yichen.mall.trade.dto.RefundRejectRequest;
import com.yichen.mall.trade.dto.RefundReturnRequest;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderItem;
import com.yichen.mall.trade.entity.Refund;
import com.yichen.mall.trade.entity.RefundItem;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.enums.RefundStatus;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.RefundItemMapper;
import com.yichen.mall.trade.mapper.RefundMapper;
import com.yichen.mall.trade.support.AfterSaleWindow;
import com.yichen.mall.trade.support.ReturnTimeoutWindow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 售后服务单测：整单/单品申请、退货退款中间态、审核退款、拒绝/撤销回退与库存回补。
 *
 * <p>重点锁定四条不变量：金额只能由服务端算、额度靠条件累加占用与释放、
 * 状态流转必须带 fromStatus 条件、只有真正抢到流转权的那次才回补库存。
 */
class RefundServiceTest {

    private static final Long USER_ID = 7L;
    private static final Long ORDER_ID = 100L;
    private static final Long REFUND_ID = 900L;
    private static final String ORDER_NO = "OM202612180001";

    private RefundMapper refundMapper;
    private RefundItemMapper refundItemMapper;
    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private SkuMapper skuMapper;
    private StockLogService stockLogService;
    private ObjectProvider<RefundGateway> gatewayProvider;
    private RefundGateway gateway;
    private RefundDiffPayService refundDiffPayService;
    private CouponService couponService;
    private RefundReasonService refundReasonService;
    private PointService pointService;
    private NoticeService noticeService;
    private RefundService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        refundMapper = mock(RefundMapper.class);
        refundItemMapper = mock(RefundItemMapper.class);
        orderMapper = mock(OrderMapper.class);
        orderItemMapper = mock(OrderItemMapper.class);
        skuMapper = mock(SkuMapper.class);
        stockLogService = mock(StockLogService.class);
        gatewayProvider = mock(ObjectProvider.class);
        gateway = mock(RefundGateway.class);
        refundDiffPayService = mock(RefundDiffPayService.class);
        couponService = mock(CouponService.class);
        refundReasonService = mock(RefundReasonService.class);
        pointService = mock(PointService.class);
        noticeService = mock(NoticeService.class);
        when(refundReasonService.resolveForApply(anyInt(), any(), any()))
                .thenAnswer(inv -> new String[]{null, inv.getArgument(2)});
        when(gatewayProvider.getIfAvailable()).thenReturn(gateway);
        when(refundMapper.insert(any(Refund.class))).thenAnswer(inv -> {
            Refund saved = inv.getArgument(0);
            saved.setId(REFUND_ID);
            return 1;
        });
        when(refundItemMapper.insert(any(RefundItem.class))).thenReturn(1);
        service = new RefundService(refundMapper, refundItemMapper, orderMapper, orderItemMapper,
                skuMapper, stockLogService, gatewayProvider, new AfterSaleWindow(15),
                refundDiffPayService, couponService, refundReasonService, pointService,
                new ReturnTimeoutWindow(7), noticeService);
    }

    // ---------- 申请 ----------

    @Test
    void applyWholeOrderTakesPayAmountAndMovesOrderToRefunding() {
        Order order = order(OrderStatus.PAID.getCode());
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(
                item(11L, "30.00", 2), item(12L, "39.00", 1)));
        when(orderMapper.reserveRefundAmount(ORDER_ID, new BigDecimal("99.00"))).thenReturn(1);
        when(orderMapper.transitStatus(eq(ORDER_ID), eq(OrderStatus.PAID.getCode()),
                eq(OrderStatus.REFUNDING.getCode()), isNull(), isNull())).thenReturn(1);

        Map<String, Object> result = service.apply(USER_ID, ORDER_ID, applyRequest());

        assertEquals(ORDER_NO, result.get("orderNo"));
        assertEquals(new BigDecimal("99.00"), result.get("amount"));
        assertEquals(RefundStatus.PENDING.getCode(), result.get("status"));
        assertEquals(OrderStatus.PAID.getCode(), result.get("orderStatusBefore"));
        assertEquals("仅退款", result.get("typeLabel"));
        assertEquals(2, result.get("itemCount"));
        assertEquals(3, result.get("quantityTotal"));
        ArgumentCaptor<Refund> captor = ArgumentCaptor.forClass(Refund.class);
        verify(refundMapper).insert(captor.capture());
        assertTrue(captor.getValue().getRefundNo().startsWith("RF"));
        verify(refundItemMapper, times(2)).insert(any(RefundItem.class));
    }

    // ---------- M29 运费 ----------

    @Test
    void applyWholeOrderExcludesFreightFromRefundAmount() {
        Order order = order(OrderStatus.PAID.getCode());
        order.setFreightAmount(new BigDecimal("8.00"));
        order.setPayAmount(new BigDecimal("107.00"));
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(
                item(11L, "30.00", 2), item(12L, "39.00", 1)));
        // 运费不进退款单：只占 99.00 的商品额度
        when(orderMapper.reserveRefundAmount(ORDER_ID, new BigDecimal("99.00"))).thenReturn(1);
        when(orderMapper.transitStatus(eq(ORDER_ID), eq(OrderStatus.PAID.getCode()),
                eq(OrderStatus.REFUNDING.getCode()), isNull(), isNull())).thenReturn(1);

        Map<String, Object> result = service.apply(USER_ID, ORDER_ID, applyRequest());

        assertEquals(new BigDecimal("99.00"), result.get("amount"));
        verify(orderMapper).reserveRefundAmount(ORDER_ID, new BigDecimal("99.00"));
    }

    @Test
    void applyByItemsCapsWholeOrderRefundToGoodsPayable() {
        Order order = order(OrderStatus.SHIPPED.getCode());
        order.setFreightAmount(new BigDecimal("8.00"));
        order.setPayAmount(new BigDecimal("107.00"));
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "100.00", 1)));
        when(orderMapper.reserveRefundAmount(ORDER_ID, new BigDecimal("99.00"))).thenReturn(1);
        when(orderMapper.transitStatus(eq(ORDER_ID), eq(OrderStatus.SHIPPED.getCode()),
                eq(OrderStatus.REFUNDING.getCode()), isNull(), isNull())).thenReturn(1);

        Map<String, Object> result = service.applyByItems(USER_ID, ORDER_ID, itemRequest(1, 11L, 1));

        // 可退上限是「实付 − 运费」= 99：明细 100 元在覆盖全部件数时被收敛到 99，运费不进额度
        assertEquals(new BigDecimal("99.00"), result.get("amount"));
        verify(orderMapper).reserveRefundAmount(ORDER_ID, new BigDecimal("99.00"));
    }

    @Test
    void applyByItemsRejectsPartialRefundBeyondRemainingAmount() {
        Order order = order(OrderStatus.SHIPPED.getCode());
        order.setPayAmount(new BigDecimal("100.00"));
        // 已经退过 50 元，剩余额度只够 50
        order.setRefundedAmount(new BigDecimal("50.00"));
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(
                item(11L, "100.00", 1), item(12L, "100.00", 1)));

        // 只退其中一件（不覆盖剩余全部件数）时不允许吞掉优惠差额，仍按单价×件数校验
        BizException ex = assertThrows(BizException.class, () -> service.applyByItems(USER_ID, ORDER_ID,
                itemRequest(1, 12L, 1)));

        assertTrue(ex.getMessage().contains("超出可退金额"));
        verify(orderMapper, never()).reserveRefundAmount(anyLong(), any());
    }

    @Test
    void approveWholeOrderMarksFreightRefundedOnce() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.PAID.getCode(), 1));
        when(refundMapper.transitStatus(eq(REFUND_ID), eq(RefundStatus.PENDING.getCode()),
                eq(RefundStatus.REFUNDED.getCode()), isNull(), eq("admin"),
                any(), any(), isNull(), isNull())).thenReturn(1);
        when(gateway.refund(ORDER_ID, "RF20261218000001", new BigDecimal("99.00")))
                .thenReturn(new RefundGateway.RefundResult("mock", "MRFP20261218001"));
        when(refundItemMapper.selectByRefundId(REFUND_ID)).thenReturn(List.of(
                refundItem(11L, "30.00", 2), refundItem(12L, "39.00", 1)));
        when(skuMapper.adjustStock(anyLong(), anyInt())).thenReturn(1);
        Order settled = order(OrderStatus.PAID.getCode());
        settled.setFreightAmount(new BigDecimal("8.00"));
        settled.setPayAmount(new BigDecimal("107.00"));
        settled.setRefundedAmount(new BigDecimal("99.00"));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(settled);
        when(orderMapper.transitStatus(ORDER_ID, OrderStatus.PAID.getCode(),
                OrderStatus.REFUNDED.getCode(), null, null)).thenReturn(1);

        service.approve(REFUND_ID, "admin");

        // 商品部分退完即整单退款：订单转已退款 + 运费单独标记已退（幂等条件更新由 SQL 保证）
        verify(orderMapper).transitStatus(ORDER_ID, OrderStatus.PAID.getCode(),
                OrderStatus.REFUNDED.getCode(), null, null);
        verify(orderMapper).markRefundedFreight(ORDER_ID);
    }

    @Test
    void applyWholeOrderCapsToRemainingAmountAfterPartialRefund() {
        Order order = order(OrderStatus.PAID.getCode());
        order.setRefundedAmount(new BigDecimal("30.00"));
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(12L, "39.00", 3)));
        when(orderMapper.reserveRefundAmount(ORDER_ID, new BigDecimal("69.00"))).thenReturn(1);
        when(orderMapper.transitStatus(eq(ORDER_ID), eq(OrderStatus.PAID.getCode()),
                eq(OrderStatus.REFUNDING.getCode()), isNull(), isNull())).thenReturn(1);

        Map<String, Object> result = service.apply(USER_ID, ORDER_ID, applyRequest());

        // 实付 99 已退 30，剩余 69；明细 39×3=117 超额度，整单退款收敛到 69
        assertEquals(new BigDecimal("69.00"), result.get("amount"));
        verify(orderMapper).reserveRefundAmount(ORDER_ID, new BigDecimal("69.00"));
    }

    @Test
    void applyByItemsPartialKeepsOrderStatus() {
        Order order = order(OrderStatus.SHIPPED.getCode());
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(
                item(11L, "30.00", 2), item(12L, "39.00", 1)));
        when(orderMapper.reserveRefundAmount(ORDER_ID, new BigDecimal("30.00"))).thenReturn(1);

        Map<String, Object> result = service.applyByItems(USER_ID, ORDER_ID,
                itemRequest(1, 11L, 1));

        assertEquals(new BigDecimal("30.00"), result.get("amount"));
        assertEquals(1, result.get("itemCount"));
        assertEquals(1, result.get("quantityTotal"));
        verify(orderMapper, never()).transitStatus(anyLong(), anyInt(), anyInt(), any(), any());
    }

    @Test
    void applyByItemsSnapshotsDictionaryNameAndCode() {
        Order order = order(OrderStatus.SHIPPED.getCode());
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 2)));
        when(orderMapper.reserveRefundAmount(ORDER_ID, new BigDecimal("30.00"))).thenReturn(1);
        when(refundReasonService.resolveForApply(eq(2), eq("QUALITY_ISSUE"), isNull()))
                .thenReturn(new String[]{"QUALITY_ISSUE", "质量问题（破损 / 瑕疵）"});
        AfterSaleApplyRequest request = itemRequest(2, 11L, 1);
        request.setReason(null);
        request.setReasonCode("QUALITY_ISSUE");

        Map<String, Object> result = service.applyByItems(USER_ID, ORDER_ID, request);

        assertEquals("质量问题（破损 / 瑕疵）", result.get("reason"));
        assertEquals("QUALITY_ISSUE", result.get("reasonCode"));
        ArgumentCaptor<Refund> captor = ArgumentCaptor.forClass(Refund.class);
        verify(refundMapper).insert(captor.capture());
        assertEquals("QUALITY_ISSUE", captor.getValue().getReasonCode());
        assertEquals("质量问题（破损 / 瑕疵）", captor.getValue().getReason());
    }

    @Test
    void summaryAggregatesByReasonTypeAndKeepsUnclassified() {
        Refund quality = refund(RefundStatus.PENDING.getCode(), OrderStatus.SHIPPED.getCode(), 2);
        quality.setReason("质量问题（破损 / 瑕疵）");
        quality.setReasonCode("QUALITY_ISSUE");
        quality.setQuantityTotal(2);
        quality.setAmount(new BigDecimal("60.00"));
        Refund legacy = refund(RefundStatus.PENDING.getCode(), OrderStatus.SHIPPED.getCode(), 1);
        legacy.setReason("7天无理由");
        legacy.setQuantityTotal(1);
        legacy.setAmount(new BigDecimal("39.00"));
        when(refundMapper.selectList(any())).thenReturn(List.of(quality, legacy));
        when(refundReasonService.adminList(null, null)).thenReturn(List.of(
                Map.of("code", "QUALITY_ISSUE", "name", "质量问题（破损 / 瑕疵）")));

        Map<String, Object> summary = service.summary(7);

        Map<String, Object> total = (Map<String, Object>) summary.get("total");
        assertEquals(2, total.get("count"));
        assertEquals(3, total.get("quantity"));
        assertEquals(new BigDecimal("99.00"), total.get("amount"));
        List<Map<String, Object>> byReason = (List<Map<String, Object>>) summary.get("byReason");
        assertEquals(1, byReason.size());
        assertEquals("QUALITY_ISSUE", byReason.get(0).get("code"));
        assertEquals("质量问题（破损 / 瑕疵）", byReason.get(0).get("name"));
        assertEquals(new BigDecimal("66.7"), byReason.get(0).get("share"));
        Map<String, Object> unclassified = (Map<String, Object>) summary.get("unclassified");
        assertEquals(1, unclassified.get("count"));
        assertEquals(1, unclassified.get("quantity"));
        List<Map<String, Object>> byType = (List<Map<String, Object>>) summary.get("byType");
        assertEquals(3, byType.size());
        assertEquals("仅退款", byType.get(0).get("label"));
        assertEquals(new BigDecimal("33.3"), byType.get(0).get("share"));
    }

    @Test
    void applyByItemsCoversAllRemainingMovesOrderToRefunding() {
        Order order = order(OrderStatus.COMPLETED.getCode());
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 1)));
        when(orderMapper.reserveRefundAmount(anyLong(), any())).thenReturn(1);
        when(orderMapper.transitStatus(eq(ORDER_ID), eq(OrderStatus.COMPLETED.getCode()),
                eq(OrderStatus.REFUNDING.getCode()), isNull(), isNull())).thenReturn(1);

        service.applyByItems(USER_ID, ORDER_ID, itemRequest(1, 11L, 1));

        verify(orderMapper).transitStatus(ORDER_ID, OrderStatus.COMPLETED.getCode(),
                OrderStatus.REFUNDING.getCode(), null, null);
    }

    @Test
    void completedOrderBeyondWindowIsRejectedOnApply() {
        Order order = order(OrderStatus.COMPLETED.getCode());
        order.setFinishTime(LocalDateTime.now().minusDays(16));
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order);

        BizException ex = assertThrows(BizException.class,
                () -> service.apply(USER_ID, ORDER_ID, applyRequest()));

        assertTrue(ex.getMessage().contains("已超过售后期限"));
        assertTrue(ex.getMessage().contains("15"));
        verify(refundMapper, never()).insert(any(Refund.class));
        verify(orderMapper, never()).reserveRefundAmount(anyLong(), any());
    }

    @Test
    void completedOrderBeyondWindowIsRejectedOnApplyByItems() {
        Order order = order(OrderStatus.COMPLETED.getCode());
        order.setFinishTime(LocalDateTime.now().minusDays(20));
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 1)));

        BizException ex = assertThrows(BizException.class, () -> service.applyByItems(USER_ID,
                ORDER_ID, itemRequest(1, 11L, 1)));

        assertTrue(ex.getMessage().contains("已超过售后期限"));
    }

    @Test
    void completedOrderWithinWindowCanApply() {
        Order order = order(OrderStatus.COMPLETED.getCode());
        order.setFinishTime(LocalDateTime.now().minusDays(10));
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 1)));
        when(orderMapper.reserveRefundAmount(anyLong(), any())).thenReturn(1);
        when(orderMapper.transitStatus(eq(ORDER_ID), eq(OrderStatus.COMPLETED.getCode()),
                eq(OrderStatus.REFUNDING.getCode()), isNull(), isNull())).thenReturn(1);

        Map<String, Object> result = service.apply(USER_ID, ORDER_ID, applyRequest());

        assertEquals(RefundStatus.PENDING.getCode(), result.get("status"));
        verify(refundMapper).insert(any(Refund.class));
    }

    @Test
    void windowZeroDisablesAfterSaleLimit() {
        service = new RefundService(refundMapper, refundItemMapper, orderMapper, orderItemMapper,
                skuMapper, stockLogService, gatewayProvider, new AfterSaleWindow(0),
                refundDiffPayService, couponService, refundReasonService, pointService,
                new ReturnTimeoutWindow(7), noticeService);
        Order order = order(OrderStatus.COMPLETED.getCode());
        order.setFinishTime(LocalDateTime.now().minusDays(365));
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 1)));
        when(orderMapper.reserveRefundAmount(anyLong(), any())).thenReturn(1);
        when(orderMapper.transitStatus(eq(ORDER_ID), eq(OrderStatus.COMPLETED.getCode()),
                eq(OrderStatus.REFUNDING.getCode()), isNull(), isNull())).thenReturn(1);

        service.apply(USER_ID, ORDER_ID, applyRequest());

        verify(refundMapper).insert(any(Refund.class));
    }

    @Test
    void applyByItemsRejectsReturnTypeForUnshippedOrder() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.PAID.getCode()));

        assertThrows(BizException.class, () -> service.applyByItems(USER_ID, ORDER_ID,
                itemRequest(2, 11L, 1)));
        verify(refundMapper, never()).insert(any(Refund.class));
    }

    @Test
    void applyByItemsRejectsQuantityOverRemaining() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.SHIPPED.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 2)));
        when(refundItemMapper.sumRefundedQuantity(11L)).thenReturn(1);

        BizException ex = assertThrows(BizException.class, () -> service.applyByItems(USER_ID,
                ORDER_ID, itemRequest(1, 11L, 2)));
        assertTrue(ex.getMessage().contains("最多可售后 1 件"));
    }

    @Test
    void applyByItemsRejectsFullyRefundedLine() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.SHIPPED.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 1)));
        when(refundItemMapper.sumRefundedQuantity(11L)).thenReturn(1);

        assertThrows(BizException.class, () -> service.applyByItems(USER_ID, ORDER_ID,
                itemRequest(1, 11L, 1)));
    }

    @Test
    void applyByItemsRejectsForeignOrderItem() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.SHIPPED.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 1)));

        assertThrows(BizException.class, () -> service.applyByItems(USER_ID, ORDER_ID,
                itemRequest(1, 99L, 1)));
    }

    @Test
    void applyByItemsRejectsDuplicateLines() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.SHIPPED.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 3)));
        AfterSaleApplyRequest request = itemRequest(1, 11L, 1);
        request.getItems().add(row(11L, 2));

        assertThrows(BizException.class, () -> service.applyByItems(USER_ID, ORDER_ID, request));
    }

    @Test
    void applyByItemsCapsToRemainingQuotaAfterPartialRefund() {
        Order order = order(OrderStatus.SHIPPED.getCode());
        // 实付 99 已退 80，剩余额度 19，明细单价 30：覆盖剩余全部件数时收敛到 19，总额才不会超过实付
        order.setRefundedAmount(new BigDecimal("80.00"));
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 1)));
        when(orderMapper.reserveRefundAmount(ORDER_ID, new BigDecimal("19.00"))).thenReturn(1);
        when(orderMapper.transitStatus(eq(ORDER_ID), eq(OrderStatus.SHIPPED.getCode()),
                eq(OrderStatus.REFUNDING.getCode()), isNull(), isNull())).thenReturn(1);

        Map<String, Object> result = service.applyByItems(USER_ID, ORDER_ID, itemRequest(1, 11L, 1));

        assertEquals(new BigDecimal("19.00"), result.get("amount"));
        verify(orderMapper).reserveRefundAmount(ORDER_ID, new BigDecimal("19.00"));
    }

    @Test
    void applyByItemsRejectsWhenReserveLosesRace() {
        Order order = order(OrderStatus.SHIPPED.getCode());
        order.setRefundedAmount(new BigDecimal("80.00"));
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 1)));
        // 并发抢额度失败（条件更新 0 行）仍要报错，不能落一张超额度的售后单
        when(orderMapper.reserveRefundAmount(ORDER_ID, new BigDecimal("19.00"))).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> service.applyByItems(USER_ID, ORDER_ID,
                itemRequest(1, 11L, 1)));

        assertTrue(ex.getMessage().contains("超出可退金额"));
    }

    @Test
    void applyRejectsWhenInProgressRefundExists() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.PAID.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 1)));
        when(refundMapper.selectInProgressByOrderId(ORDER_ID))
                .thenReturn(refund(RefundStatus.WAIT_RETURN.getCode(), OrderStatus.SHIPPED.getCode(), 2));

        assertThrows(BizException.class, () -> service.apply(USER_ID, ORDER_ID, applyRequest()));
        verify(refundMapper, never()).insert(any(Refund.class));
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
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.UNPAID.getCode()));
        assertThrows(BizException.class, () -> service.apply(USER_ID, ORDER_ID, applyRequest()));
    }

    @Test
    void applyRejectsWhenOrderAlreadyRefunding() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.REFUNDING.getCode()));
        assertThrows(BizException.class, () -> service.apply(USER_ID, ORDER_ID, applyRequest()));
    }

    @Test
    void applyFailsWhenOrderStatusChangedConcurrently() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.PAID.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "99.00", 1)));
        when(orderMapper.reserveRefundAmount(anyLong(), any())).thenReturn(1);
        when(orderMapper.transitStatus(anyLong(), anyInt(), anyInt(), any(), any())).thenReturn(0);

        assertThrows(BizException.class, () -> service.apply(USER_ID, ORDER_ID, applyRequest()));
    }

    @Test
    void applyRetriesOnRefundNoCollision() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.PAID.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "99.00", 1)));
        when(orderMapper.reserveRefundAmount(anyLong(), any())).thenReturn(1);
        when(orderMapper.transitStatus(anyLong(), anyInt(), anyInt(), any(), any())).thenReturn(1);
        when(refundMapper.insert(any(Refund.class)))
                .thenThrow(new DuplicateKeyException("uk_refund_no"))
                .thenAnswer(inv -> {
                    Refund saved = inv.getArgument(0);
                    saved.setId(REFUND_ID);
                    return 1;
                });

        service.apply(USER_ID, ORDER_ID, applyRequest());

        verify(refundMapper, times(2)).insert(any(Refund.class));
    }

    // ---------- 同意 / 收货 ----------

    @Test
    void approveOnlyRefundSettlesAndCompletesOrder() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.PAID.getCode(), 1));
        when(refundMapper.transitStatus(eq(REFUND_ID), eq(RefundStatus.PENDING.getCode()),
                eq(RefundStatus.REFUNDED.getCode()), isNull(), eq("admin"),
                any(), any(), isNull(), isNull())).thenReturn(1);
        when(gateway.refund(ORDER_ID, "RF20261218000001", new BigDecimal("99.00")))
                .thenReturn(new RefundGateway.RefundResult("mock", "MRFP20261218001"));
        when(refundItemMapper.selectByRefundId(REFUND_ID)).thenReturn(List.of(
                refundItem(11L, "30.00", 2), refundItem(12L, "39.00", 1)));
        when(skuMapper.adjustStock(anyLong(), anyInt())).thenReturn(1);
        Order settled = order(OrderStatus.PAID.getCode());
        settled.setRefundedAmount(new BigDecimal("99.00"));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(settled);
        when(orderMapper.transitStatus(ORDER_ID, OrderStatus.PAID.getCode(),
                OrderStatus.REFUNDED.getCode(), null, null)).thenReturn(1);

        service.approve(REFUND_ID, "admin");

        verify(refundMapper).updateChannelInfo(REFUND_ID, "mock", "MRFP20261218001");
        verify(stockLogService).record(eq(11L), eq(StockLogType.REFUND), eq(2), eq(0),
                eq(ORDER_NO), eq("admin"), eq("退款回补库存"));
        verify(stockLogService).record(eq(12L), eq(StockLogType.REFUND), eq(1), eq(0),
                eq(ORDER_NO), eq("admin"), eq("退款回补库存"));
        verify(orderMapper).transitStatus(ORDER_ID, OrderStatus.PAID.getCode(),
                OrderStatus.REFUNDED.getCode(), null, null);
        ArgumentCaptor<NoticeMessage> notice = ArgumentCaptor.forClass(NoticeMessage.class);
        verify(noticeService, times(1)).publish(notice.capture());
        assertEquals(NoticeTypes.REFUND_DONE, notice.getValue().type());
        assertEquals(REFUND_ID, notice.getValue().bizId());
    }

    @Test
    void approveReturnRefundOnlyWaitsForReturn() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.SHIPPED.getCode(), 2));
        when(refundMapper.transitToWaitReturn(eq(REFUND_ID), eq("admin"), any())).thenReturn(1);

        service.approve(REFUND_ID, "admin");

        verify(gateway, never()).refund(anyLong(), anyString(), any());
        verify(skuMapper, never()).adjustStock(anyLong(), anyInt());
        verify(refundMapper, never()).transitStatus(anyLong(), anyInt(), anyInt(), any(), any(),
                any(), any(), any(), any());
        ArgumentCaptor<NoticeMessage> notice = ArgumentCaptor.forClass(NoticeMessage.class);
        verify(noticeService, times(1)).publish(notice.capture());
        assertEquals(NoticeTypes.REFUND_WAIT_RETURN, notice.getValue().type());
        assertTrue(notice.getValue().content().contains("7 天内寄回"),
                notice.getValue().content());
    }

    @Test
    void approveFailsWithoutClaimingStatus() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.PAID.getCode(), 1));
        when(refundMapper.transitStatus(anyLong(), anyInt(), anyInt(), any(), any(), any(), any(),
                any(), any())).thenReturn(0);

        assertThrows(BizException.class, () -> service.approve(REFUND_ID, "admin"));
        verify(gateway, never()).refund(anyLong(), anyString(), any());
        verify(noticeService, never()).publish(any());
        verify(skuMapper, never()).adjustStock(anyLong(), anyInt());
    }

    @Test
    void approveRejectsHandledRefund() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.REFUNDED.getCode(), OrderStatus.PAID.getCode(), 1));

        assertThrows(BizException.class, () -> service.approve(REFUND_ID, "admin"));
        verify(gateway, never()).refund(anyLong(), anyString(), any());
    }

    @Test
    void approveRejectsWaitReceiveRefund() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RECEIVE.getCode(), OrderStatus.SHIPPED.getCode(), 2));

        assertThrows(BizException.class, () -> service.approve(REFUND_ID, "admin"));
    }

    @Test
    void approveFailsWhenGatewayMissing() {
        when(gatewayProvider.getIfAvailable()).thenReturn(null);
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.PAID.getCode(), 1));
        when(refundMapper.transitStatus(anyLong(), anyInt(), anyInt(), any(), any(), any(), any(),
                any(), any())).thenReturn(1);

        assertThrows(BizException.class, () -> service.approve(REFUND_ID, "admin"));
    }

    @Test
    void receiveSettlesPartialRefundWithoutTouchingOrderStatus() {
        Refund refund = refund(RefundStatus.WAIT_RECEIVE.getCode(), OrderStatus.SHIPPED.getCode(), 2);
        refund.setAmount(new BigDecimal("30.00"));
        when(refundMapper.selectById(REFUND_ID)).thenReturn(refund);
        when(refundMapper.transitToRefundedAfterReceive(eq(REFUND_ID), eq("admin"), any(), any()))
                .thenReturn(1);
        when(gateway.refund(ORDER_ID, "RF20261218000001", new BigDecimal("30.00")))
                .thenReturn(new RefundGateway.RefundResult("mock", "MRFP20261218002"));
        when(refundItemMapper.selectByRefundId(REFUND_ID)).thenReturn(List.of(
                refundItem(11L, "30.00", 1)));
        when(skuMapper.adjustStock(11L, 1)).thenReturn(1);
        Order settled = order(OrderStatus.SHIPPED.getCode());
        settled.setRefundedAmount(new BigDecimal("30.00"));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(settled);

        service.receive(REFUND_ID, "admin");

        verify(refundMapper).updateChannelInfo(REFUND_ID, "mock", "MRFP20261218002");
        verify(stockLogService).record(eq(11L), eq(StockLogType.REFUND), eq(1), eq(0),
                eq(ORDER_NO), eq("admin"), eq("退款回补库存"));
        verify(orderMapper, never()).transitStatus(anyLong(), anyInt(), anyInt(), any(), any());
    }

    @Test
    void receiveRejectsWhenNotWaitReceive() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RETURN.getCode(), OrderStatus.SHIPPED.getCode(), 2));

        assertThrows(BizException.class, () -> service.receive(REFUND_ID, "admin"));
        verify(gateway, never()).refund(anyLong(), anyString(), any());
    }

    // ---------- 退货物流 ----------

    @Test
    void returnShipMovesToWaitReceive() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RETURN.getCode(), OrderStatus.SHIPPED.getCode(), 2));
        when(refundMapper.transitToWaitReceive(eq(REFUND_ID), eq("顺丰速运"), eq("SF123"), any()))
                .thenReturn(1);

        service.returnShip(USER_ID, REFUND_ID, returnRequest());

        verify(refundMapper).transitToWaitReceive(eq(REFUND_ID), eq("顺丰速运"), eq("SF123"), any());
    }

    @Test
    void returnShipRejectsWrongStatus() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.SHIPPED.getCode(), 2));

        assertThrows(BizException.class,
                () -> service.returnShip(USER_ID, REFUND_ID, returnRequest()));
    }

    @Test
    void returnShipRejectsForeignRefund() {
        Refund other = refund(RefundStatus.WAIT_RETURN.getCode(), OrderStatus.SHIPPED.getCode(), 2);
        other.setUserId(USER_ID + 1);
        when(refundMapper.selectById(REFUND_ID)).thenReturn(other);

        assertThrows(BizException.class,
                () -> service.returnShip(USER_ID, REFUND_ID, returnRequest()));
    }

    // ---------- 撤销 / 拒绝 ----------

    @Test
    void cancelPendingReleasesQuotaAndRollsOrderBack() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.SHIPPED.getCode(), 2));
        when(refundMapper.transitCancel(REFUND_ID, RefundStatus.PENDING.getCode(),
                "user:" + USER_ID)).thenReturn(1);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.REFUNDING.getCode()));
        when(orderMapper.transitStatus(ORDER_ID, OrderStatus.REFUNDING.getCode(),
                OrderStatus.SHIPPED.getCode(), null, null)).thenReturn(1);

        service.cancel(USER_ID, REFUND_ID);

        verify(orderMapper).releaseRefundAmount(ORDER_ID, new BigDecimal("99.00"));
        verify(orderMapper).transitStatus(ORDER_ID, OrderStatus.REFUNDING.getCode(),
                OrderStatus.SHIPPED.getCode(), null, null);
    }

    @Test
    void cancelWaitReturnReleasesQuotaWithoutOrderRollback() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RETURN.getCode(), OrderStatus.SHIPPED.getCode(), 2));
        when(refundMapper.transitCancel(REFUND_ID, RefundStatus.WAIT_RETURN.getCode(),
                "user:" + USER_ID)).thenReturn(1);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.SHIPPED.getCode()));

        service.cancel(USER_ID, REFUND_ID);

        verify(orderMapper).releaseRefundAmount(ORDER_ID, new BigDecimal("99.00"));
        verify(orderMapper, never()).transitStatus(anyLong(), anyInt(), anyInt(), any(), any());
    }

    @Test
    void cancelRejectsWaitReceive() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RECEIVE.getCode(), OrderStatus.SHIPPED.getCode(), 2));

        assertThrows(BizException.class, () -> service.cancel(USER_ID, REFUND_ID));
        verify(orderMapper, never()).releaseRefundAmount(anyLong(), any());
    }

    @Test
    void cancelRejectsForeignRefund() {
        Refund other = refund(RefundStatus.PENDING.getCode(), OrderStatus.PAID.getCode(), 1);
        other.setUserId(USER_ID + 1);
        when(refundMapper.selectById(REFUND_ID)).thenReturn(other);

        assertThrows(BizException.class, () -> service.cancel(USER_ID, REFUND_ID));
    }

    @Test
    void cancelRejectsTerminalRefund() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.REJECTED.getCode(), OrderStatus.PAID.getCode(), 1));

        assertThrows(BizException.class, () -> service.cancel(USER_ID, REFUND_ID));
    }

    @Test
    void rejectPendingReleasesQuotaAndRollsOrderBack() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.SHIPPED.getCode(), 2));
        when(refundMapper.transitStatus(eq(REFUND_ID), eq(RefundStatus.PENDING.getCode()),
                eq(RefundStatus.REJECTED.getCode()), eq("已拆封"), eq("admin"),
                any(), isNull(), isNull(), isNull())).thenReturn(1);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.REFUNDING.getCode()));
        when(orderMapper.transitStatus(ORDER_ID, OrderStatus.REFUNDING.getCode(),
                OrderStatus.SHIPPED.getCode(), null, null)).thenReturn(1);

        service.reject(REFUND_ID, rejectRequest(), "admin");

        verify(orderMapper).releaseRefundAmount(ORDER_ID, new BigDecimal("99.00"));
        verify(skuMapper, never()).adjustStock(anyLong(), anyInt());
    }

    @Test
    void rejectWaitReceiveByInspectionDoesNotReplenish() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RECEIVE.getCode(), OrderStatus.SHIPPED.getCode(), 2));
        when(refundMapper.transitStatus(eq(REFUND_ID), eq(RefundStatus.WAIT_RECEIVE.getCode()),
                eq(RefundStatus.REJECTED.getCode()), eq("已拆封"), eq("admin"),
                any(), isNull(), isNull(), isNull())).thenReturn(1);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.SHIPPED.getCode()));

        service.reject(REFUND_ID, rejectRequest(), "admin");

        verify(orderMapper).releaseRefundAmount(ORDER_ID, new BigDecimal("99.00"));
        verify(skuMapper, never()).adjustStock(anyLong(), anyInt());
        verify(orderMapper, never()).transitStatus(anyLong(), anyInt(), anyInt(), any(), any());
    }

    @Test
    void rejectRejectsWaitReturn() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RETURN.getCode(), OrderStatus.SHIPPED.getCode(), 2));

        assertThrows(BizException.class, () -> service.reject(REFUND_ID, rejectRequest(), "admin"));
    }

    @Test
    void rejectFailsWhenOrderRollbackLost() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.PAID.getCode(), 1));
        when(refundMapper.transitStatus(anyLong(), anyInt(), anyInt(), any(), any(), any(), any(),
                any(), any())).thenReturn(1);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.REFUNDING.getCode()));
        when(orderMapper.transitStatus(anyLong(), anyInt(), anyInt(), any(), any())).thenReturn(0);

        assertThrows(BizException.class, () -> service.reject(REFUND_ID, rejectRequest(), "admin"));
    }

    // ---------- 查询 ----------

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
    void listByOrderIncludesItems() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.SHIPPED.getCode()));
        Refund refund = refund(RefundStatus.WAIT_RECEIVE.getCode(), OrderStatus.SHIPPED.getCode(), 2);
        when(refundMapper.listByOrderId(ORDER_ID)).thenReturn(List.of(refund));
        when(refundItemMapper.selectByRefundId(REFUND_ID))
                .thenReturn(List.of(refundItem(11L, "30.00", 2)));

        List<Map<String, Object>> list = service.listByOrder(USER_ID, ORDER_ID);

        assertEquals(1, list.size());
        assertEquals("待商家收货", list.get(0).get("statusLabel"));
        assertEquals("退货退款", list.get(0).get("typeLabel"));
        assertEquals(1, ((List<?>) list.get(0).get("items")).size());
    }

    @Test
    void adminPageMapsStatusLabel() {
        Page<Refund> page = new Page<>(1, 10);
        page.setRecords(List.of(refund(RefundStatus.WAIT_RETURN.getCode(),
                OrderStatus.SHIPPED.getCode(), 2)));
        page.setTotal(1);
        when(refundMapper.selectPage(any(), any())).thenReturn(page);

        PageResult<Map<String, Object>> result = service.adminPage(4, 2, null, 1, 10);

        assertEquals(1L, result.getTotal());
        assertEquals("待买家退货", result.getRecords().get(0).get("statusLabel"));
        assertEquals("退货退款", result.getRecords().get(0).get("typeLabel"));
    }

    @Test
    void adminDetailIncludesItemsAndLogistics() {
        Refund refund = refund(RefundStatus.WAIT_RECEIVE.getCode(), OrderStatus.SHIPPED.getCode(), 2);
        refund.setReturnCompany("顺丰速运");
        refund.setReturnTrackingNo("SF123");
        when(refundMapper.selectById(REFUND_ID)).thenReturn(refund);
        when(refundItemMapper.selectByRefundId(REFUND_ID))
                .thenReturn(List.of(refundItem(11L, "30.00", 1)));

        Map<String, Object> detail = service.adminDetail(REFUND_ID);

        assertEquals("顺丰速运", detail.get("returnCompany"));
        assertEquals(1, ((List<?>) detail.get("items")).size());
    }

    // ---------- fixtures ----------

    private Order order(int status) {
        Order order = new Order();
        order.setId(ORDER_ID);
        order.setOrderNo(ORDER_NO);
        order.setUserId(USER_ID);
        order.setStatus(status);
        order.setPayAmount(new BigDecimal("99.00"));
        order.setRefundedAmount(BigDecimal.ZERO);
        return order;
    }

    private OrderItem item(Long id, String price, int quantity) {
        OrderItem item = new OrderItem();
        item.setId(id);
        item.setOrderId(ORDER_ID);
        item.setSkuId(id);
        item.setSpuId(id + 1000);
        item.setSkuName("商品" + id);
        item.setSkuPrice(new BigDecimal(price));
        item.setQuantity(quantity);
        item.setTotalAmount(new BigDecimal(price).multiply(BigDecimal.valueOf(quantity)));
        return item;
    }

    private RefundItem refundItem(Long skuId, String price, int quantity) {
        RefundItem item = new RefundItem();
        item.setRefundId(REFUND_ID);
        item.setOrderItemId(skuId);
        item.setSkuId(skuId);
        item.setSkuName("商品" + skuId);
        item.setSkuPrice(new BigDecimal(price));
        item.setQuantity(quantity);
        item.setAmount(new BigDecimal(price).multiply(BigDecimal.valueOf(quantity)));
        return item;
    }

    // ---------- 超时关闭（M86） ----------

    @Test
    void closeTimeoutReleasesQuotaAndRollsOrderBack() {
        String reason = "超过 7 天未寄回商品，系统自动关闭";
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RETURN.getCode(), OrderStatus.SHIPPED.getCode(), 2));
        when(refundMapper.transitClose(eq(REFUND_ID), eq(RefundStatus.WAIT_RETURN.getCode()),
                eq(reason), any(), eq(ReturnTimeoutWindow.SYSTEM_OPERATOR))).thenReturn(1);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.REFUNDING.getCode()));
        when(orderMapper.transitStatus(ORDER_ID, OrderStatus.REFUNDING.getCode(),
                OrderStatus.SHIPPED.getCode(), null, null)).thenReturn(1);

        Map<String, Object> view = service.closeTimeout(REFUND_ID, reason);

        assertEquals(RefundStatus.WAIT_RETURN.getCode(), view.get("status"));
        verify(orderMapper).releaseRefundAmount(ORDER_ID, new BigDecimal("99.00"));
        verify(orderMapper).transitStatus(ORDER_ID, OrderStatus.REFUNDING.getCode(),
                OrderStatus.SHIPPED.getCode(), null, null);
        // 关闭不伪造库存事实：不调库存调整、不写库存流水
        verify(skuMapper, never()).adjustStock(anyLong(), anyInt());
        verify(stockLogService, never()).record(anyLong(), any(), anyInt(), anyInt(),
                any(), any(), any());
    }

    @Test
    void closeTimeoutKeepsOrderWhenNotRefunding() {
        String reason = "超过 7 天未寄回商品，系统自动关闭";
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RETURN.getCode(), OrderStatus.SHIPPED.getCode(), 2));
        when(refundMapper.transitClose(anyLong(), anyInt(), anyString(), any(), anyString())).thenReturn(1);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(OrderStatus.SHIPPED.getCode()));

        service.closeTimeout(REFUND_ID, reason);

        verify(orderMapper).releaseRefundAmount(ORDER_ID, new BigDecimal("99.00"));
        verify(orderMapper, never()).transitStatus(anyLong(), anyInt(), anyInt(), any(), any());
    }

    @Test
    void closeTimeoutRejectsNonWaitReturn() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RECEIVE.getCode(), OrderStatus.SHIPPED.getCode(), 2));

        assertThrows(BizException.class,
                () -> service.closeTimeout(REFUND_ID, "超过 7 天未寄回商品，系统自动关闭"));
        verify(refundMapper, never()).transitClose(anyLong(), anyInt(), anyString(), any(), anyString());
    }

    @Test
    void closeTimeoutFailsWhenStatusAlreadyMoved() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RETURN.getCode(), OrderStatus.SHIPPED.getCode(), 2));
        when(refundMapper.transitClose(anyLong(), anyInt(), anyString(), any(), anyString())).thenReturn(0);

        assertThrows(BizException.class,
                () -> service.closeTimeout(REFUND_ID, "超过 7 天未寄回商品，系统自动关闭"));
        verify(orderMapper, never()).releaseRefundAmount(anyLong(), any());
    }

    private Refund refund(int status, int statusBefore, int type) {
        Refund refund = new Refund();
        refund.setId(REFUND_ID);
        refund.setRefundNo("RF20261218000001");
        refund.setOrderId(ORDER_ID);
        refund.setOrderNo(ORDER_NO);
        refund.setUserId(USER_ID);
        refund.setAmount(new BigDecimal("99.00"));
        refund.setRefundType(type);
        refund.setItemCount(1);
        refund.setQuantityTotal(1);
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

    private AfterSaleApplyRequest itemRequest(int type, Long orderItemId, int quantity) {
        AfterSaleApplyRequest request = new AfterSaleApplyRequest();
        request.setType(type);
        request.setReason("尺寸不合适");
        request.setItems(new ArrayList<>(List.of(row(orderItemId, quantity))));
        return request;
    }

    private RefundItemRequest row(Long orderItemId, int quantity) {
        RefundItemRequest row = new RefundItemRequest();
        row.setOrderItemId(orderItemId);
        row.setQuantity(quantity);
        return row;
    }

    private RefundRejectRequest rejectRequest() {
        RefundRejectRequest request = new RefundRejectRequest();
        request.setRejectReason("已拆封");
        return request;
    }

    private RefundItem refundItem(Long skuId, int quantity) {
        RefundItem item = new RefundItem();
        item.setRefundId(REFUND_ID);
        item.setOrderItemId(skuId);
        item.setSkuId(skuId);
        item.setSkuName("商品" + skuId);
        item.setSkuPrice(new BigDecimal("30.00"));
        item.setQuantity(quantity);
        item.setAmount(new BigDecimal("30.00").multiply(BigDecimal.valueOf(quantity)));
        return item;
    }

    private RefundReturnRequest returnRequest() {
        RefundReturnRequest request = new RefundReturnRequest();
        request.setCompany("顺丰速运");
        request.setTrackingNo("SF123");
        return request;
    }

    private AfterSaleApplyRequest exchangeItemRequest(Long orderItemId, int quantity,
                                                      Long exchangeSkuId) {
        AfterSaleApplyRequest request = itemRequest(3, orderItemId, quantity);
        request.getItems().get(0).setExchangeSkuId(exchangeSkuId);
        return request;
    }

    private Sku sku(Long id, Long spuId, String name, String price, int status) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setSpuId(spuId);
        sku.setName(name);
        sku.setPrice(new BigDecimal(price));
        sku.setStatus(status);
        return sku;
    }

    // ---------- 换货 ----------

    @Test
    void applyExchangeHasNoAmountAndKeepsOrderStatus() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.SHIPPED.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 2)));

        Map<String, Object> result = service.applyByItems(USER_ID, ORDER_ID,
                itemRequest(3, 11L, 2));

        assertEquals(0, new BigDecimal("0").compareTo((BigDecimal) result.get("amount")),
                "换货金额恒为 0，不接受前端金额");
        assertEquals("换货", result.get("typeLabel"));
        assertEquals(3, result.get("type"));
        verify(orderMapper, never()).reserveRefundAmount(anyLong(), any(BigDecimal.class));
        verify(orderMapper, never()).transitStatus(anyLong(), anyInt(), anyInt(), any(), any());
    }

    @Test
    void applyExchangeRejectsUnshippedOrder() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.PAID.getCode()));

        BizException ex = assertThrows(BizException.class,
                () -> service.applyByItems(USER_ID, ORDER_ID, itemRequest(3, 11L, 1)));
        assertTrue(ex.getMessage().contains("未发货订单只能申请仅退款"));
        verify(refundMapper, never()).insert(any(Refund.class));
    }

    @Test
    void applyExchangeCountsExchangedQuantityAsConsumed() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.SHIPPED.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 1)));
        when(refundItemMapper.sumExchangedQuantity(11L)).thenReturn(1);

        BizException ex = assertThrows(BizException.class,
                () -> service.applyByItems(USER_ID, ORDER_ID, itemRequest(3, 11L, 1)));
        assertTrue(ex.getMessage().contains("已全部售后"));
    }

    @Test
    void approveExchangeMovesToWaitReturnWithoutRefund() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.PENDING.getCode(), OrderStatus.SHIPPED.getCode(), 3));
        when(refundMapper.transitToWaitReturn(eq(REFUND_ID), anyString(),
                any(LocalDateTime.class))).thenReturn(1);

        service.approve(REFUND_ID, "admin");

        verify(refundMapper).transitToWaitReturn(eq(REFUND_ID), anyString(),
                any(LocalDateTime.class));
        verify(gateway, never()).refund(anyLong(), anyString(), any(BigDecimal.class));
    }

    @Test
    void receiveExchangeMovesToWaitReshipAndReplenishesStock() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RECEIVE.getCode(),
                        OrderStatus.SHIPPED.getCode(), 3));
        when(refundMapper.transitToWaitReship(eq(REFUND_ID), anyString(),
                any(LocalDateTime.class))).thenReturn(1);
        when(refundItemMapper.selectByRefundId(REFUND_ID)).thenReturn(List.of(
                refundItem(11L, 1)));
        when(skuMapper.adjustStock(11L, 1)).thenReturn(1);

        service.receive(REFUND_ID, "admin");

        verify(refundMapper).transitToWaitReship(eq(REFUND_ID), anyString(),
                any(LocalDateTime.class));
        verify(stockLogService).record(eq(11L), eq(StockLogType.EXCHANGE_RETURN), eq(1), eq(0),
                eq(ORDER_NO), eq("admin"), anyString());
        verify(gateway, never()).refund(anyLong(), anyString(), any(BigDecimal.class));
        verify(refundMapper, never()).transitToRefundedAfterReceive(anyLong(), anyString(),
                any(LocalDateTime.class), any(LocalDateTime.class));
    }

    @Test
    void reshipExchangeDeductsStockAndCompletes() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RESHIP.getCode(),
                        OrderStatus.SHIPPED.getCode(), 3));
        when(refundItemMapper.selectByRefundId(REFUND_ID)).thenReturn(List.of(
                refundItem(11L, 1)));
        when(skuMapper.adjustStock(11L, -1)).thenReturn(1);
        when(refundMapper.transitToExchanged(eq(REFUND_ID), anyString(), anyString(),
                any(LocalDateTime.class))).thenReturn(1);

        service.reship(REFUND_ID, returnRequest(), "admin");

        verify(skuMapper).adjustStock(11L, -1);
        verify(stockLogService).record(eq(11L), eq(StockLogType.EXCHANGE_SHIP), eq(-1), eq(1),
                eq(ORDER_NO), eq("admin"), anyString());
        verify(refundMapper).transitToExchanged(eq(REFUND_ID), eq("顺丰速运"), eq("SF123"),
                any(LocalDateTime.class));
        verify(gateway, never()).refund(anyLong(), anyString(), any(BigDecimal.class));
        ArgumentCaptor<NoticeMessage> notice = ArgumentCaptor.forClass(NoticeMessage.class);
        verify(noticeService, times(1)).publish(notice.capture());
        assertEquals(NoticeTypes.EXCHANGE_RESHIPPED, notice.getValue().type());
        assertTrue(notice.getValue().content().contains("SF123"), notice.getValue().content());
    }

    @Test
    void reshipExchangeFailsWholeTransactionWhenStockInsufficient() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RESHIP.getCode(),
                        OrderStatus.SHIPPED.getCode(), 3));
        when(refundItemMapper.selectByRefundId(REFUND_ID)).thenReturn(List.of(
                refundItem(11L, 2)));
        when(skuMapper.adjustStock(11L, -2)).thenReturn(0);

        BizException ex = assertThrows(BizException.class,
                () -> service.reship(REFUND_ID, returnRequest(), "admin"));

        assertTrue(ex.getMessage().contains("库存不足"));
        verify(refundMapper, never()).transitToExchanged(anyLong(), anyString(), anyString(),
                any(LocalDateTime.class));
    }

    @Test
    void reshipRejectsNonExchangeRefund() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RESHIP.getCode(),
                        OrderStatus.SHIPPED.getCode(), 2));

        BizException ex = assertThrows(BizException.class,
                () -> service.reship(REFUND_ID, returnRequest(), "admin"));

        assertTrue(ex.getMessage().contains("只有换货单需要补发"));
        verify(skuMapper, never()).adjustStock(anyLong(), anyInt());
    }

    // ---------- 换规格（M16） ----------

    @Test
    void applyExchangeWithTargetSkuStoresTargetSnapshot() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.SHIPPED.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 2)));
        when(skuMapper.selectById(21L)).thenReturn(sku(21L, 1011L, "商品11-大码", "30.00", 1));

        Map<String, Object> result = service.applyByItems(USER_ID, ORDER_ID,
                exchangeItemRequest(11L, 1, 21L));

        assertEquals(3, result.get("type"));
        ArgumentCaptor<RefundItem> captor = ArgumentCaptor.forClass(RefundItem.class);
        verify(refundItemMapper).insert(captor.capture());
        RefundItem saved = captor.getValue();
        assertEquals(21L, saved.getExchangeSkuId());
        assertEquals("商品11-大码", saved.getExchangeSkuName());
        assertEquals(0, new BigDecimal("30.00").compareTo(saved.getExchangeSkuPrice()));
        assertEquals(11L, saved.getSkuId(), "原 SKU 仍保留，收货按它回补库存");
        assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) result.get("amount")),
                "换货单头金额恒为 0");
    }

    @Test
    void applyExchangeToExpensiveTargetMarksDiffCollect() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.SHIPPED.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 2)));
        when(skuMapper.selectById(21L)).thenReturn(sku(21L, 1011L, "商品11-大码", "35.00", 1));

        Map<String, Object> result = service.applyByItems(USER_ID, ORDER_ID,
                exchangeItemRequest(11L, 2, 21L));

        ArgumentCaptor<Refund> captor = ArgumentCaptor.forClass(Refund.class);
        verify(refundMapper).insert(captor.capture());
        Refund saved = captor.getValue();
        assertEquals(RefundDiffPayService.DIRECTION_COLLECT, saved.getDiffDirection(),
                "更贵 → 补收方向");
        assertEquals(0, new BigDecimal("10.00").compareTo(saved.getDiffAmount()),
                "(35 − 30) × 2 = 10 元待补");
        assertEquals(2, result.get("diffDirection"));
        assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) result.get("amount")),
                "换货单头金额仍为 0，补款走独立补款单");
    }

    @Test
    void applyExchangeToCheaperTargetStoresDiffAmount() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.SHIPPED.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 2)));
        when(skuMapper.selectById(21L)).thenReturn(sku(21L, 1011L, "商品11-小码", "25.00", 1));

        Map<String, Object> result = service.applyByItems(USER_ID, ORDER_ID,
                exchangeItemRequest(11L, 2, 21L));

        ArgumentCaptor<Refund> captor = ArgumentCaptor.forClass(Refund.class);
        verify(refundMapper).insert(captor.capture());
        Refund saved = captor.getValue();
        assertEquals(0, new BigDecimal("10.00").compareTo(saved.getDiffAmount()),
                "(30 − 25) × 2 = 10 元差价");
        assertNull(saved.getDiffRefundNo(), "申请阶段不动钱，凭证等补发时才落");
        assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) result.get("amount")),
                "换货单头金额仍为 0");
        assertEquals(0, new BigDecimal("10.00").compareTo((BigDecimal) result.get("diffAmount")));
    }

    @Test
    void applyExchangeAtSamePriceHasNoDiff() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.SHIPPED.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 2)));
        when(skuMapper.selectById(21L)).thenReturn(sku(21L, 1011L, "商品11-大码", "30.00", 1));

        Map<String, Object> result = service.applyByItems(USER_ID, ORDER_ID,
                exchangeItemRequest(11L, 1, 21L));

        ArgumentCaptor<Refund> captor = ArgumentCaptor.forClass(Refund.class);
        verify(refundMapper).insert(captor.capture());
        assertNull(captor.getValue().getDiffAmount());
        assertNull(result.get("diffAmount"));
    }

    @Test
    void applyExchangeSumsDiffAcrossLinesAndSkipsOriginalExchange() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.SHIPPED.getCode()));
        when(orderItemMapper.selectList(any()))
                .thenReturn(List.of(item(11L, "30.00", 1), item(12L, "50.00", 2)));
        when(skuMapper.selectById(21L)).thenReturn(sku(21L, 1011L, "商品11-小码", "25.00", 1));

        AfterSaleApplyRequest request = itemRequest(3, 11L, 1);
        RefundItemRequest second = new RefundItemRequest();
        second.setOrderItemId(12L);
        second.setQuantity(2);
        request.getItems().add(second);
        request.getItems().get(0).setExchangeSkuId(21L);

        Map<String, Object> result = service.applyByItems(USER_ID, ORDER_ID, request);

        assertEquals(0, new BigDecimal("5.00").compareTo((BigDecimal) result.get("diffAmount")),
                "只有换规格那行算差价，原样换的行不计");
    }

    @Test
    void reshipExchangeRefundsDiffAfterDispatching() {
        Refund pending = refund(RefundStatus.WAIT_RESHIP.getCode(),
                OrderStatus.SHIPPED.getCode(), 3);
        pending.setDiffAmount(new BigDecimal("10.00"));
        when(refundMapper.selectById(REFUND_ID)).thenReturn(pending);
        when(refundItemMapper.selectByRefundId(REFUND_ID)).thenReturn(List.of(
                refundItem(11L, 1)));
        when(skuMapper.adjustStock(11L, -1)).thenReturn(1);
        when(refundMapper.transitToExchanged(eq(REFUND_ID), anyString(), anyString(),
                any(LocalDateTime.class))).thenReturn(1);
        when(gateway.refund(eq(ORDER_ID), eq("RF20261218000001D"), any(BigDecimal.class)))
                .thenReturn(new RefundGateway.RefundResult("mock", "MRFD20261219001"));

        service.reship(REFUND_ID, returnRequest(), "admin");

        ArgumentCaptor<BigDecimal> amount = ArgumentCaptor.forClass(BigDecimal.class);
        verify(gateway).refund(eq(ORDER_ID), eq("RF20261218000001D"), amount.capture());
        assertEquals(0, new BigDecimal("10.00").compareTo(amount.getValue()));
        verify(refundMapper).updateDiffRefund(eq(REFUND_ID), eq("MRFD20261219001"),
                any(LocalDateTime.class));
    }

    @Test
    void reshipExchangeSkipsDiffRefundWhenAlreadySettled() {
        Refund pending = refund(RefundStatus.WAIT_RESHIP.getCode(),
                OrderStatus.SHIPPED.getCode(), 3);
        pending.setDiffAmount(new BigDecimal("10.00"));
        pending.setDiffRefundNo("MRFD20261219001");
        when(refundMapper.selectById(REFUND_ID)).thenReturn(pending);
        when(refundItemMapper.selectByRefundId(REFUND_ID)).thenReturn(List.of(
                refundItem(11L, 1)));
        when(skuMapper.adjustStock(11L, -1)).thenReturn(1);
        when(refundMapper.transitToExchanged(eq(REFUND_ID), anyString(), anyString(),
                any(LocalDateTime.class))).thenReturn(1);

        service.reship(REFUND_ID, returnRequest(), "admin");

        verify(gateway, never()).refund(anyLong(), anyString(), any(BigDecimal.class));
        verify(refundMapper, never()).updateDiffRefund(anyLong(), anyString(),
                any(LocalDateTime.class));
    }

    @Test
    void applyExchangeRejectsCrossSpuTarget() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.SHIPPED.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 2)));
        when(skuMapper.selectById(21L)).thenReturn(sku(21L, 9999L, "别的商品", "30.00", 1));

        BizException ex = assertThrows(BizException.class,
                () -> service.applyByItems(USER_ID, ORDER_ID, exchangeItemRequest(11L, 1, 21L)));

        assertTrue(ex.getMessage().contains("同款商品"));
        verify(refundMapper, never()).insert(any(Refund.class));
    }

    @Test
    void applyExchangeRejectsOfflineTargetSku() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.SHIPPED.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 2)));
        when(skuMapper.selectById(21L)).thenReturn(sku(21L, 1011L, "商品11-大码", "30.00", 0));

        BizException ex = assertThrows(BizException.class,
                () -> service.applyByItems(USER_ID, ORDER_ID, exchangeItemRequest(11L, 1, 21L)));

        assertTrue(ex.getMessage().contains("已下架"));
        verify(refundMapper, never()).insert(any(Refund.class));
    }

    @Test
    void applyExchangeRejectsSameSkuAsTarget() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.SHIPPED.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 2)));

        BizException ex = assertThrows(BizException.class,
                () -> service.applyByItems(USER_ID, ORDER_ID, exchangeItemRequest(11L, 1, 11L)));

        assertTrue(ex.getMessage().contains("与原规格相同"));
        verify(skuMapper, never()).selectById(anyLong());
    }

    @Test
    void applyExchangeIgnoresTargetSkuForNonExchangeType() {
        when(orderMapper.selectByIdForUpdate(ORDER_ID))
                .thenReturn(order(OrderStatus.SHIPPED.getCode()));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, "30.00", 2)));
        when(orderMapper.reserveRefundAmount(ORDER_ID, new BigDecimal("30.00"))).thenReturn(1);

        AfterSaleApplyRequest request = exchangeItemRequest(11L, 1, 21L);
        request.setType(2);
        Map<String, Object> result = service.applyByItems(USER_ID, ORDER_ID, request);

        assertEquals(2, result.get("type"));
        verify(skuMapper, never()).selectById(anyLong());
        ArgumentCaptor<RefundItem> captor = ArgumentCaptor.forClass(RefundItem.class);
        verify(refundItemMapper).insert(captor.capture());
        assertNull(captor.getValue().getExchangeSkuId());
    }

    @Test
    void reshipExchangeDeductsTargetSkuInsteadOfOriginal() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RESHIP.getCode(),
                        OrderStatus.SHIPPED.getCode(), 3));
        RefundItem line = refundItem(11L, 1);
        line.setExchangeSkuId(21L);
        line.setExchangeSkuName("商品11-大码");
        line.setExchangeSkuPrice(new BigDecimal("30.00"));
        when(refundItemMapper.selectByRefundId(REFUND_ID)).thenReturn(List.of(line));
        when(skuMapper.adjustStock(21L, -1)).thenReturn(1);
        when(refundMapper.transitToExchanged(eq(REFUND_ID), anyString(), anyString(),
                any(LocalDateTime.class))).thenReturn(1);

        service.reship(REFUND_ID, returnRequest(), "admin");

        verify(skuMapper).adjustStock(21L, -1);
        verify(skuMapper, never()).adjustStock(eq(11L), anyInt());
        verify(stockLogService).record(eq(21L), eq(StockLogType.EXCHANGE_SHIP), eq(-1), eq(1),
                eq(ORDER_NO), eq("admin"), anyString());
    }

    @Test
    void reshipExchangeNamesTargetSkuWhenStockShort() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(RefundStatus.WAIT_RESHIP.getCode(),
                        OrderStatus.SHIPPED.getCode(), 3));
        RefundItem line = refundItem(11L, 2);
        line.setExchangeSkuId(21L);
        line.setExchangeSkuName("商品11-大码");
        when(refundItemMapper.selectByRefundId(REFUND_ID)).thenReturn(List.of(line));
        when(skuMapper.adjustStock(21L, -2)).thenReturn(0);

        BizException ex = assertThrows(BizException.class,
                () -> service.reship(REFUND_ID, returnRequest(), "admin"));

        assertTrue(ex.getMessage().contains("商品11-大码"));
        verify(refundMapper, never()).transitToExchanged(anyLong(), anyString(), anyString(),
                any(LocalDateTime.class));
    }
}
