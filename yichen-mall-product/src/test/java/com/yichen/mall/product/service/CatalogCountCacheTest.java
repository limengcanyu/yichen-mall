package com.yichen.mall.product.service;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 列表总数缓存（M48-1）：命中不重算、TTL 过期重算、关闭即直算、容量上限清理。
 */
class CatalogCountCacheTest {

    private final AtomicLong clock = new AtomicLong(1_000_000L);

    private CatalogCountCache cache(long ttlSeconds, int maxSize) {
        return new CatalogCountCache(ttlSeconds, maxSize, clock::get);
    }

    @Test
    void reusesValueWithinTtl() {
        CatalogCountCache cache = cache(30, 512);
        AtomicInteger calls = new AtomicInteger();

        assertEquals(7L, cache.total("plat|-|-|-|-", () -> calls.incrementAndGet() * 7L));
        assertEquals(7L, cache.total("plat|-|-|-|-", () -> calls.incrementAndGet() * 7L));

        assertEquals(1, calls.get());
        assertEquals(1, cache.size());
    }

    @Test
    void recountsAfterTtl() {
        CatalogCountCache cache = cache(30, 512);
        AtomicInteger calls = new AtomicInteger();
        cache.total("k", calls::incrementAndGet);

        clock.addAndGet(29_999L);
        cache.total("k", calls::incrementAndGet);
        assertEquals(1, calls.get());

        clock.addAndGet(1L);
        cache.total("k", calls::incrementAndGet);
        assertEquals(2, calls.get());
    }

    @Test
    void disabledTtlAlwaysComputesAndStoresNothing() {
        CatalogCountCache cache = cache(0, 512);
        AtomicInteger calls = new AtomicInteger();

        cache.total("k", calls::incrementAndGet);
        cache.total("k", calls::incrementAndGet);

        assertEquals(2, calls.get());
        assertEquals(0, cache.size());
    }

    @Test
    void distinctKeysAreIndependent() {
        CatalogCountCache cache = cache(30, 512);

        assertEquals(1L, cache.total("plat|-|-|-|-", () -> 1L));
        assertEquals(2L, cache.total("plat|-|手机|-|-", () -> 2L));
        assertEquals(3L, cache.total("7|-|-|-|-", () -> 3L));

        assertEquals(3, cache.size());
    }

    @Test
    void evictsWhenCapacityExceeded() {
        CatalogCountCache cache = cache(30, 2);

        cache.total("a", () -> 1L);
        cache.total("b", () -> 2L);
        // 第三条插入前超限：都未过期 → 整体清空后只留新的一条
        cache.total("c", () -> 3L);

        assertEquals(1, cache.size());
        assertEquals(3L, cache.total("c", () -> 99L));
    }

    @Test
    void expiredEntriesAreDroppedBeforeCapacityClear() {
        CatalogCountCache cache = cache(10, 2);
        cache.total("a", () -> 1L);
        cache.total("b", () -> 2L);

        clock.addAndGet(10_000L);
        cache.total("c", () -> 3L);

        // 前两条已过期，只清过期项即可，不必整体清空
        assertEquals(1, cache.size());
        assertEquals(3L, cache.total("c", () -> 99L));
    }

    @Test
    void raiseToOverwritesOnlyWhenLarger() {
        CatalogCountCache cache = cache(30, 512);
        cache.total("k", () -> 5L);

        cache.raiseTo("k", 3L);
        assertEquals(5L, cache.total("k", () -> 100L));

        cache.raiseTo("k", 9L);
        assertEquals(9L, cache.total("k", () -> 100L));
    }

    @Test
    void raiseToDoesNothingWhenCacheDisabled() {
        CatalogCountCache cache = cache(0, 512);

        cache.raiseTo("k", 9L);

        assertEquals(0, cache.size());
    }

    @Test
    void invalidateClearsAll() {
        CatalogCountCache cache = cache(30, 512);
        cache.total("a", () -> 1L);

        cache.invalidate();

        assertEquals(0, cache.size());
    }
}
