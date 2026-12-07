package com.yichen.mall.trade.enums;

import com.yichen.mall.common.exception.BizException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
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
}
