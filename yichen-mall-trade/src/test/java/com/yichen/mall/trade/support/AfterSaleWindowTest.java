package com.yichen.mall.trade.support;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.enums.OrderStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 售后期限策略单测：锁定锚点、剩余天数取整、截止当天可申请与关闭开关四条口径。
 */
class AfterSaleWindowTest {

    private static final LocalDateTime FINISH = LocalDateTime.of(2026, 12, 1, 10, 0);

    private Order completed(LocalDateTime finishTime) {
        Order order = new Order();
        order.setId(1L);
        order.setStatus(OrderStatus.COMPLETED.getCode());
        order.setFinishTime(finishTime);
        return order;
    }

    @Test
    void deadlineIsFinishTimePlusWindow() {
        AfterSaleWindow window = new AfterSaleWindow(15);
        assertEquals(FINISH.plusDays(15), window.deadline(completed(FINISH)));
    }

    @Test
    void deadlineOnlyAppliesToCompletedOrders() {
        AfterSaleWindow window = new AfterSaleWindow(15);
        Order shipped = completed(FINISH);
        shipped.setStatus(OrderStatus.SHIPPED.getCode());

        assertNull(window.deadline(shipped));
        assertFalse(window.expired(shipped, FINISH.plusDays(100)));
    }

    @Test
    void missingFinishTimeIsTreatedAsNoLimit() {
        AfterSaleWindow window = new AfterSaleWindow(15);

        assertNull(window.deadline(completed(null)));
        assertFalse(window.expired(completed(null), LocalDateTime.now().plusYears(1)));
    }

    @Test
    void zeroOrNegativeWindowDisablesLimit() {
        assertNull(new AfterSaleWindow(0).deadline(completed(FINISH)));
        assertNull(new AfterSaleWindow(-1).deadline(completed(FINISH)));
        assertFalse(new AfterSaleWindow(0).expired(completed(FINISH), FINISH.plusYears(1)));
    }

    @Test
    void deadlineDayItselfIsStillAllowed() {
        AfterSaleWindow window = new AfterSaleWindow(15);
        LocalDateTime deadline = FINISH.plusDays(15);

        assertFalse(window.expired(completed(FINISH), deadline));
        assertEquals(0L, window.daysLeft(completed(FINISH), deadline));
        assertTrue(window.expired(completed(FINISH), deadline.plusSeconds(1)));
    }

    @Test
    void daysLeftRoundsUpAndNeverNegative() {
        AfterSaleWindow window = new AfterSaleWindow(15);

        assertEquals(15L, window.daysLeft(completed(FINISH), FINISH));
        assertEquals(5L, window.daysLeft(completed(FINISH), FINISH.plusDays(10)));
        assertEquals(1L, window.daysLeft(completed(FINISH), FINISH.plusDays(14).plusHours(1)));
        assertEquals(0L, window.daysLeft(completed(FINISH), FINISH.plusDays(30)));
    }

    @Test
    void checkRejectsExpiredOrderWithWindowDaysInMessage() {
        AfterSaleWindow window = new AfterSaleWindow(15);
        Order expired = completed(LocalDateTime.now().minusDays(16));

        BizException ex = assertThrows(BizException.class, () -> window.check(expired));
        assertTrue(ex.getMessage().contains("15"));
    }

    @Test
    void checkPassesWithinWindow() {
        AfterSaleWindow window = new AfterSaleWindow(15);
        window.check(completed(LocalDateTime.now().minusDays(1)));
    }
}
