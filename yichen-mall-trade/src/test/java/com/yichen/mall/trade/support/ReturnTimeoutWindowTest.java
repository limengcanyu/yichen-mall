package com.yichen.mall.trade.support;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 待买家退货时限单测（M86）：锁三条边界——到期日当天仍可操作、次日起才算超期、
 * {@code <= 0} 时整体关闭（不扫表、不出文案）。
 */
class ReturnTimeoutWindowTest {

    private static final LocalDateTime ANCHOR = LocalDateTime.of(2027, 1, 1, 10, 30);

    @Test
    void deadlineIsAnchorDatePlusDays() {
        ReturnTimeoutWindow window = new ReturnTimeoutWindow(7);

        assertEquals(LocalDate.of(2027, 1, 8), window.deadline(ANCHOR));
        assertTrue(window.enabled());
        assertEquals(7, window.getDays());
    }

    @Test
    void deadlineDayStillOperable() {
        ReturnTimeoutWindow window = new ReturnTimeoutWindow(7);
        LocalDateTime lastMoment = LocalDateTime.of(2027, 1, 8, 23, 59, 59);

        assertFalse(window.expired(ANCHOR, lastMoment));
        assertEquals(0L, window.overdueDays(ANCHOR, lastMoment));
    }

    @Test
    void nextDayIsOverdue() {
        ReturnTimeoutWindow window = new ReturnTimeoutWindow(7);

        assertTrue(window.expired(ANCHOR, LocalDateTime.of(2027, 1, 9, 0, 0)));
        assertEquals(1L, window.overdueDays(ANCHOR, LocalDateTime.of(2027, 1, 9, 0, 0)));
        assertEquals(3L, window.overdueDays(ANCHOR, LocalDateTime.of(2027, 1, 11, 8, 0)));
    }

    @Test
    void sameDayApplyIsNotOverdue() {
        ReturnTimeoutWindow window = new ReturnTimeoutWindow(7);

        assertFalse(window.expired(ANCHOR, LocalDateTime.of(2027, 1, 3, 9, 0)));
        assertTrue(window.overdueDays(ANCHOR, LocalDateTime.of(2027, 1, 3, 9, 0)) < 0);
    }

    @Test
    void zeroDaysDisablesEverything() {
        ReturnTimeoutWindow window = new ReturnTimeoutWindow(0);

        assertFalse(window.enabled());
        assertNull(window.deadline(ANCHOR));
        assertNull(window.scanCutoff(LocalDateTime.of(2027, 2, 1, 0, 0)));
        assertFalse(window.expired(ANCHOR, LocalDateTime.of(2028, 1, 1, 0, 0)));
    }

    @Test
    void nullAnchorNeverExpires() {
        ReturnTimeoutWindow window = new ReturnTimeoutWindow(7);

        assertNull(window.deadline(null));
        assertFalse(window.expired(null, LocalDateTime.of(2027, 3, 1, 0, 0)));
        assertEquals(0L, window.overdueDays(null, LocalDateTime.of(2027, 3, 1, 0, 0)));
    }

    @Test
    void scanCutoffIsStartOfDayMinusDays() {
        ReturnTimeoutWindow window = new ReturnTimeoutWindow(7);

        assertEquals(LocalDateTime.of(2026, 12, 25, 0, 0),
                window.scanCutoff(LocalDateTime.of(2027, 1, 1, 10, 30)));
    }

    @Test
    void closeReasonCarriesConfiguredDays() {
        assertEquals("超过 7 天未寄回商品，系统自动关闭", new ReturnTimeoutWindow(7).closeReason());
        assertEquals("超过 3 天未寄回商品，系统自动关闭", new ReturnTimeoutWindow(3).closeReason());
    }
}
