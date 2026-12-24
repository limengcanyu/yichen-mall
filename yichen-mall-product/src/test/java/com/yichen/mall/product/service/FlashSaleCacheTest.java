package com.yichen.mall.product.service;

import com.yichen.mall.product.entity.FlashSale;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 限时折扣读缓存单测（M48-2）：锁住 TTL 复用与过期、关闭开关、租户隔离、容量兜底与主动失效。
 */
class FlashSaleCacheTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);

    private FlashSaleCache cache(long ttlSeconds, int maxSize) {
        return new FlashSaleCache(ttlSeconds, maxSize, now::get);
    }

    private FlashSale sale(long id) {
        FlashSale sale = new FlashSale();
        sale.setId(id);
        sale.setTenantId(0L);
        sale.setName("活动" + id);
        sale.setStartTime(LocalDateTime.now().minusHours(1));
        sale.setEndTime(LocalDateTime.now().plusHours(1));
        sale.setEnabled(1);
        return sale;
    }

    @Test
    void reusesValueWithinTtl() {
        FlashSaleCache cache = cache(30, 16);
        AtomicInteger loads = new AtomicInteger();

        List<FlashSale> first = cache.enabled(0L, () -> {
            loads.incrementAndGet();
            return List.of(sale(1L));
        });
        now.addAndGet(29_000L);
        List<FlashSale> second = cache.enabled(0L, () -> {
            loads.incrementAndGet();
            return List.of(sale(2L));
        });

        assertEquals(1, loads.get());
        assertSame(first, second);
        assertEquals(1L, second.get(0).getId());
    }

    @Test
    void reloadsAfterTtl() {
        FlashSaleCache cache = cache(30, 16);
        AtomicInteger loads = new AtomicInteger();

        cache.enabled(0L, () -> {
            loads.incrementAndGet();
            return List.of(sale(1L));
        });
        now.addAndGet(30_000L);
        List<FlashSale> refreshed = cache.enabled(0L, () -> {
            loads.incrementAndGet();
            return List.of(sale(2L));
        });

        assertEquals(2, loads.get());
        assertEquals(2L, refreshed.get(0).getId());
    }

    @Test
    void disabledTtlAlwaysLoadsAndStoresNothing() {
        FlashSaleCache cache = cache(0, 16);
        AtomicInteger loads = new AtomicInteger();

        cache.enabled(0L, () -> {
            loads.incrementAndGet();
            return List.of(sale(1L));
        });
        cache.enabled(0L, () -> {
            loads.incrementAndGet();
            return List.of(sale(1L));
        });

        assertEquals(2, loads.get());
        assertEquals(0, cache.size());
    }

    @Test
    void tenantsAreIndependent() {
        FlashSaleCache cache = cache(30, 16);
        AtomicInteger loads = new AtomicInteger();

        cache.enabled(0L, () -> {
            loads.incrementAndGet();
            return List.of(sale(1L));
        });
        List<FlashSale> other = cache.enabled(7L, () -> {
            loads.incrementAndGet();
            return List.of(sale(2L));
        });

        assertEquals(2, loads.get());
        assertEquals(2L, other.get(0).getId());
        assertEquals(2, cache.size());
    }

    @Test
    void evictsWhenCapacityExceeded() {
        FlashSaleCache cache = cache(30, 2);
        AtomicInteger loads = new AtomicInteger();

        for (long tenant = 0; tenant < 3; tenant++) {
            long id = tenant;
            cache.enabled(tenant, () -> {
                loads.incrementAndGet();
                return List.of(sale(id));
            });
        }

        assertEquals(3, loads.get());
        // 超限先清过期（没有），仍超限整体清空后只留最后一家
        assertEquals(1, cache.size());
    }

    @Test
    void expiredEntriesAreDroppedBeforeCapacityClear() {
        FlashSaleCache cache = cache(30, 2);
        AtomicInteger loads = new AtomicInteger();

        cache.enabled(0L, () -> {
            loads.incrementAndGet();
            return List.of(sale(1L));
        });
        now.addAndGet(31_000L);
        cache.enabled(1L, () -> {
            loads.incrementAndGet();
            return List.of(sale(2L));
        });
        cache.enabled(2L, () -> {
            loads.incrementAndGet();
            return List.of(sale(3L));
        });

        // 租户 0 的条目已过期被清掉，容量没超，租户 1、2 都留着
        assertEquals(3, loads.get());
        assertEquals(2, cache.size());
        assertTrue(now.get() > 1_000_000L);
    }

    @Test
    void invalidateClearsAll() {
        FlashSaleCache cache = cache(30, 16);
        AtomicInteger loads = new AtomicInteger();
        cache.enabled(0L, () -> {
            loads.incrementAndGet();
            return List.of(sale(1L));
        });

        cache.invalidate();
        assertEquals(0, cache.size());

        cache.enabled(0L, () -> {
            loads.incrementAndGet();
            return List.of(sale(1L));
        });
        assertEquals(2, loads.get());
    }
}
