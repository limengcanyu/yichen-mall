package com.yichen.mall.trade.enums;

import com.yichen.mall.common.exception.BizException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 订单状态机流转规则单测（纯逻辑，不依赖数据库）。
 */
class OrderStatusTest {

    @Test
    void unpaidCanTransitToPaidOrCancelled() {
        assertDoesNotThrow(() -> OrderStatus.UNPAID.checkTransitTo(OrderStatus.PAID));
        assertDoesNotThrow(() -> OrderStatus.UNPAID.checkTransitTo(OrderStatus.CANCELLED));
    }

    @Test
    void paidCanOnlyShip() {
        assertDoesNotThrow(() -> OrderStatus.PAID.checkTransitTo(OrderStatus.SHIPPED));
        assertThrows(BizException.class, () -> OrderStatus.PAID.checkTransitTo(OrderStatus.COMPLETED));
        assertThrows(BizException.class, () -> OrderStatus.PAID.checkTransitTo(OrderStatus.CANCELLED));
    }

    @Test
    void shippedCanOnlyComplete() {
        assertDoesNotThrow(() -> OrderStatus.SHIPPED.checkTransitTo(OrderStatus.COMPLETED));
        assertThrows(BizException.class, () -> OrderStatus.SHIPPED.checkTransitTo(OrderStatus.SHIPPED));
    }

    @Test
    void terminalStatesCannotTransit() {
        assertThrows(BizException.class, () -> OrderStatus.CANCELLED.checkTransitTo(OrderStatus.UNPAID));
        assertThrows(BizException.class, () -> OrderStatus.COMPLETED.checkTransitTo(OrderStatus.SHIPPED));
    }

    @Test
    void paidStatesCanApplyRefund() {
        assertDoesNotThrow(() -> OrderStatus.PAID.checkTransitTo(OrderStatus.REFUNDING));
        assertDoesNotThrow(() -> OrderStatus.SHIPPED.checkTransitTo(OrderStatus.REFUNDING));
        assertDoesNotThrow(() -> OrderStatus.COMPLETED.checkTransitTo(OrderStatus.REFUNDING));
    }

    @Test
    void paidStatesCanBeRefundedDirectly() {
        // 分次售后把剩余明细退完时，订单可能从未进过「退款中」
        assertDoesNotThrow(() -> OrderStatus.PAID.checkTransitTo(OrderStatus.REFUNDED));
        assertDoesNotThrow(() -> OrderStatus.SHIPPED.checkTransitTo(OrderStatus.REFUNDED));
        assertDoesNotThrow(() -> OrderStatus.COMPLETED.checkTransitTo(OrderStatus.REFUNDED));
        assertThrows(BizException.class, () -> OrderStatus.UNPAID.checkTransitTo(OrderStatus.REFUNDED));
        assertThrows(BizException.class,
                () -> OrderStatus.CANCELLED.checkTransitTo(OrderStatus.REFUNDED));
    }

    @Test
    void unpaidCannotApplyRefund() {
        assertThrows(BizException.class, () -> OrderStatus.UNPAID.checkTransitTo(OrderStatus.REFUNDING));
        assertThrows(BizException.class, () -> OrderStatus.CANCELLED.checkTransitTo(OrderStatus.REFUNDING));
    }

    @Test
    void refundingCanRefundOrRollback() {
        assertDoesNotThrow(() -> OrderStatus.REFUNDING.checkTransitTo(OrderStatus.REFUNDED));
        assertDoesNotThrow(() -> OrderStatus.REFUNDING.checkTransitTo(OrderStatus.PAID));
        assertDoesNotThrow(() -> OrderStatus.REFUNDING.checkTransitTo(OrderStatus.SHIPPED));
        assertDoesNotThrow(() -> OrderStatus.REFUNDING.checkTransitTo(OrderStatus.COMPLETED));
        assertThrows(BizException.class, () -> OrderStatus.REFUNDING.checkTransitTo(OrderStatus.UNPAID));
        assertThrows(BizException.class, () -> OrderStatus.REFUNDING.checkTransitTo(OrderStatus.CANCELLED));
    }

    @Test
    void refundedIsTerminal() {
        assertThrows(BizException.class, () -> OrderStatus.REFUNDED.checkTransitTo(OrderStatus.REFUNDING));
        assertThrows(BizException.class, () -> OrderStatus.REFUNDED.checkTransitTo(OrderStatus.CANCELLED));
    }

    @Test
    void refundableOnlyForPaidStates() {
        assertTrue(OrderStatus.PAID.refundable());
        assertTrue(OrderStatus.SHIPPED.refundable());
        assertTrue(OrderStatus.COMPLETED.refundable());
        assertFalse(OrderStatus.UNPAID.refundable());
        assertFalse(OrderStatus.CANCELLED.refundable());
        assertFalse(OrderStatus.REFUNDING.refundable());
        assertFalse(OrderStatus.REFUNDED.refundable());
    }
}
