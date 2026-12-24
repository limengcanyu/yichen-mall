package com.yichen.mall.framework.cache;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 本地缓存单测（M48-4）：TTL、关闭开关、key 隔离、容量兜底、失效、peek/put，以及同一 key 的防击穿。
 */
class LocalTtlCacheTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);

    private LocalTtlCache<String, String> cache(long ttlSeconds, int maxSize) {
        return new LocalTtlCache<>(ttlSeconds, maxSize, now::get);
    }

    @Test
    void reusesValueWithinTtl() {
        LocalTtlCache<String, String> cache = cache(30, 16);
        AtomicInteger loads = new AtomicInteger();

        String first = cache.get("k", () -> "v" + loads.incrementAndGet());
        now.addAndGet(29_000L);
        String second = cache.get("k", () -> "v" + loads.incrementAndGet());

        assertEquals(1, loads.get());
        assertEquals("v1", first);
        assertEquals(first, second);
    }

    @Test
    void reloadsAfterTtl() {
        LocalTtlCache<String, String> cache = cache(30, 16);
        AtomicInteger loads = new AtomicInteger();

        cache.get("k", () -> "v" + loads.incrementAndGet());
        now.addAndGet(30_000L);
        String refreshed = cache.get("k", () -> "v" + loads.incrementAndGet());

        assertEquals(2, loads.get());
        assertEquals("v2", refreshed);
    }

    @Test
    void disabledTtlAlwaysLoadsAndStoresNothing() {
        LocalTtlCache<String, String> cache = cache(0, 16);
        AtomicInteger loads = new AtomicInteger();

        cache.get("k", () -> "v" + loads.incrementAndGet());
        cache.get("k", () -> "v" + loads.incrementAndGet());

        assertEquals(2, loads.get());
        assertEquals(0, cache.size());
        assertFalse(cache.enabled());
        assertNull(cache.peek("k"));
    }

    @Test
    void keysAreIndependent() {
        LocalTtlCache<String, String> cache = cache(30, 16);
        AtomicInteger loads = new AtomicInteger();

        cache.get("a", () -> "v" + loads.incrementAndGet());
        String other = cache.get("b", () -> "v" + loads.incrementAndGet());

        assertEquals(2, loads.get());
        assertEquals("v2", other);
        assertEquals(2, cache.size());
        assertTrue(cache.enabled());
    }

    @Test
    void evictsExpiredEntriesBeforeCapacityClear() {
        LocalTtlCache<String, String> cache = cache(30, 2);
        AtomicInteger loads = new AtomicInteger();

        cache.get("a", () -> "v" + loads.incrementAndGet());
        now.addAndGet(31_000L);
        cache.get("b", () -> "v" + loads.incrementAndGet());
        cache.get("c", () -> "v" + loads.incrementAndGet());

        // a 已过期被清掉，容量没超，b、c 都留着
        assertEquals(3, loads.get());
        assertEquals(2, cache.size());
        assertEquals("v2", cache.peek("b"));
        assertEquals("v3", cache.peek("c"));
    }

    @Test
    void clearsWhenStillOverCapacity() {
        LocalTtlCache<String, String> cache = cache(30, 2);
        AtomicInteger loads = new AtomicInteger();

        cache.get("a", () -> "v" + loads.incrementAndGet());
        cache.get("b", () -> "v" + loads.incrementAndGet());
        cache.get("c", () -> "v" + loads.incrementAndGet());

        // 没有过期项可清，整体清空后只留最后一个
        assertEquals(1, cache.size());
        assertEquals("v3", cache.peek("c"));
    }

    @Test
    void invalidateClearsAll() {
        LocalTtlCache<String, String> cache = cache(30, 16);
        AtomicInteger loads = new AtomicInteger();
        cache.get("k", () -> "v" + loads.incrementAndGet());

        cache.invalidate();
        assertEquals(0, cache.size());
        assertNull(cache.peek("k"));

        cache.get("k", () -> "v" + loads.incrementAndGet());
        assertEquals(2, loads.get());
    }

    @Test
    void invalidateDuringLoadDoesNotStoreStaleValue() {
        LocalTtlCache<String, String> cache = cache(30, 16);
        AtomicInteger loads = new AtomicInteger();

        // 加载期间发生失效（写路径改了数据）：本次结果照常返回，但不写回缓存
        String stale = cache.get("k", () -> {
            loads.incrementAndGet();
            cache.invalidate();
            return "old";
        });

        assertEquals("old", stale);
        assertEquals(0, cache.size());
        assertNull(cache.peek("k"));

        assertEquals("new", cache.get("k", () -> {
            loads.incrementAndGet();
            return "new";
        }));
        assertEquals(2, loads.get());
        assertEquals("new", cache.peek("k"));
    }

    @Test
    void peekDropsExpiredEntry() {
        LocalTtlCache<String, String> cache = cache(30, 16);
        cache.put("k", "v");

        assertEquals("v", cache.peek("k"));
        now.addAndGet(30_000L);
        assertNull(cache.peek("k"));
        assertEquals(0, cache.size());
    }

    @Test
    void putOverridesValueAndResetsClock() {
        LocalTtlCache<String, String> cache = cache(30, 16);
        cache.put("k", "v1");
        now.addAndGet(20_000L);
        cache.put("k", "v2");
        now.addAndGet(20_000L);

        // 若 put 没重置计时，这里已经 40 秒 > 30 秒会过期
        assertEquals("v2", cache.peek("k"));
    }

    @Test
    void keepsValueIdentityFromLoader() {
        LocalTtlCache<String, List<String>> cache = new LocalTtlCache<>(30, 16, now::get);
        List<String> loaded = List.of("a", "b");

        List<String> first = cache.get("k", () -> loaded);
        List<String> second = cache.get("k", () -> List.of("other"));

        assertSame(first, second);
        assertEquals(loaded, second);
    }

    @Test
    void concurrentMissLoadsOnce() throws Exception {
        LocalTtlCache<String, String> cache = cache(30, 16);
        AtomicInteger loads = new AtomicInteger();
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    try {
                        start.await();
                        cache.get("hot", () -> {
                            loads.incrementAndGet();
                            sleep(30);
                            return "v";
                        });
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertTrue(done.await(5, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        // 8 个线程同时 miss，只有 1 个真的查库，其余等它写完直接读
        assertEquals(1, loads.get());
        assertEquals("v", cache.peek("hot"));
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
