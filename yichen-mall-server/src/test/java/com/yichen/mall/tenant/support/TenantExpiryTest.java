package com.yichen.mall.tenant.support;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 店铺到期口径：长期、已到期、向上取整、临期阈值四类边界。
 */
class TenantExpiryTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 23, 10, 0);

    @Test
    void permanentShopNeverExpiresAndHasNoDaysLeft() {
        assertFalse(TenantExpiry.expired(null, NOW));
        assertNull(TenantExpiry.daysLeft(null, NOW));
        assertFalse(TenantExpiry.expiringSoon(null, NOW, 30));
    }

    @Test
    void expireAtEqualToNowCountsAsExpired() {
        assertTrue(TenantExpiry.expired(NOW, NOW));
        assertEquals(0, TenantExpiry.daysLeft(NOW, NOW));
        assertFalse(TenantExpiry.expiringSoon(NOW, NOW, 30));
    }

    @Test
    void expiredShopHasZeroDaysLeftRegardlessOfHowLongAgo() {
        assertTrue(TenantExpiry.expired(NOW.minusDays(100), NOW));
        assertEquals(0, TenantExpiry.daysLeft(NOW.minusDays(100), NOW));
    }

    @Test
    void daysLeftRoundsUpSoRemainingHoursCountAsADay() {
        assertEquals(1, TenantExpiry.daysLeft(NOW.plusHours(3), NOW));
        assertEquals(1, TenantExpiry.daysLeft(NOW.plusDays(1), NOW));
        assertEquals(2, TenantExpiry.daysLeft(NOW.plusDays(1).plusHours(1), NOW));
        assertEquals(30, TenantExpiry.daysLeft(NOW.plusDays(30), NOW));
    }

    @Test
    void expiringSoonHonorsThresholdInclusive() {
        assertTrue(TenantExpiry.expiringSoon(NOW.plusDays(30), NOW, 30));
        assertFalse(TenantExpiry.expiringSoon(NOW.plusDays(31), NOW, 30));
        assertTrue(TenantExpiry.expiringSoon(NOW.plusHours(1), NOW, 1));
    }

    @Test
    void expiringSoonCanBeTurnedOff() {
        assertFalse(TenantExpiry.expiringSoon(NOW.plusDays(1), NOW, 0));
        assertFalse(TenantExpiry.expiringSoon(NOW.plusDays(1), NOW, -5));
    }
}
