package com.yichen.mall.product.service;

import com.yichen.mall.product.entity.Category;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 分类树读缓存单测（M48-3）：锁住 TTL 复用与过期、关闭开关、租户隔离、容量兜底与主动失效。
 */
class CategoryTreeCacheTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);

    private CategoryTreeCache cache(long ttlSeconds, int maxSize) {
        return new CategoryTreeCache(ttlSeconds, maxSize, now::get);
    }

    private Category category(long id) {
        Category category = new Category();
        category.setId(id);
        category.setTenantId(0L);
        category.setName("分类" + id);
        category.setParentId(0L);
        category.setSort(0);
        category.setStatus(1);
        return category;
    }

    @Test
    void reusesValueWithinTtl() {
        CategoryTreeCache cache = cache(60, 16);
        AtomicInteger loads = new AtomicInteger();

        List<Category> first = cache.all(0L, () -> {
            loads.incrementAndGet();
            return List.of(category(1L));
        });
        now.addAndGet(59_000L);
        List<Category> second = cache.all(0L, () -> {
            loads.incrementAndGet();
            return List.of(category(2L));
        });

        assertEquals(1, loads.get());
        assertSame(first, second);
        assertEquals(1L, second.get(0).getId());
    }

    @Test
    void reloadsAfterTtl() {
        CategoryTreeCache cache = cache(60, 16);
        AtomicInteger loads = new AtomicInteger();

        cache.all(0L, () -> {
            loads.incrementAndGet();
            return List.of(category(1L));
        });
        now.addAndGet(60_000L);
        List<Category> refreshed = cache.all(0L, () -> {
            loads.incrementAndGet();
            return List.of(category(2L));
        });

        assertEquals(2, loads.get());
        assertEquals(2L, refreshed.get(0).getId());
    }

    @Test
    void disabledTtlAlwaysLoadsAndStoresNothing() {
        CategoryTreeCache cache = cache(0, 16);
        AtomicInteger loads = new AtomicInteger();

        cache.all(0L, () -> {
            loads.incrementAndGet();
            return List.of(category(1L));
        });
        cache.all(0L, () -> {
            loads.incrementAndGet();
            return List.of(category(1L));
        });

        assertEquals(2, loads.get());
        assertEquals(0, cache.size());
    }

    @Test
    void tenantsAreIndependent() {
        CategoryTreeCache cache = cache(60, 16);
        AtomicInteger loads = new AtomicInteger();

        cache.all(0L, () -> {
            loads.incrementAndGet();
            return List.of(category(1L));
        });
        List<Category> other = cache.all(7L, () -> {
            loads.incrementAndGet();
            return List.of(category(2L));
        });

        assertEquals(2, loads.get());
        assertEquals(2L, other.get(0).getId());
        assertEquals(2, cache.size());
    }

    @Test
    void evictsWhenCapacityExceeded() {
        CategoryTreeCache cache = cache(60, 2);
        AtomicInteger loads = new AtomicInteger();

        for (long tenant = 0; tenant < 3; tenant++) {
            long id = tenant;
            cache.all(tenant, () -> {
                loads.incrementAndGet();
                return List.of(category(id));
            });
        }

        assertEquals(3, loads.get());
        // 超限先清过期（没有），仍超限整体清空后只留最后一家
        assertEquals(1, cache.size());
    }

    @Test
    void expiredEntriesAreDroppedBeforeCapacityClear() {
        CategoryTreeCache cache = cache(60, 2);
        AtomicInteger loads = new AtomicInteger();

        cache.all(0L, () -> {
            loads.incrementAndGet();
            return List.of(category(1L));
        });
        now.addAndGet(61_000L);
        cache.all(1L, () -> {
            loads.incrementAndGet();
            return List.of(category(2L));
        });
        cache.all(2L, () -> {
            loads.incrementAndGet();
            return List.of(category(3L));
        });

        // 租户 0 的条目已过期被清掉，容量没超，租户 1、2 都留着
        assertEquals(3, loads.get());
        assertEquals(2, cache.size());
        assertTrue(now.get() > 1_000_000L);
    }

    @Test
    void invalidateClearsAll() {
        CategoryTreeCache cache = cache(60, 16);
        AtomicInteger loads = new AtomicInteger();
        cache.all(0L, () -> {
            loads.incrementAndGet();
            return List.of(category(1L));
        });

        cache.invalidate();
        assertEquals(0, cache.size());

        cache.all(0L, () -> {
            loads.incrementAndGet();
            return List.of(category(1L));
        });
        assertEquals(2, loads.get());
    }
}
