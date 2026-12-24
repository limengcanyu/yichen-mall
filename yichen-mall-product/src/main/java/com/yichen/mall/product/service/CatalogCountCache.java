package com.yichen.mall.product.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * 买家商品列表分页总数的本地缓存（M48-1）。
 *
 * <p>为什么要缓存：列表分页的 {@code COUNT(*)} 是全站累计耗时最高的 SQL——同一批筛选条件
 * （首页热销、分类首屏）被成千上万次重复计数、结果完全一样。缓存 key 只含筛选条件，
 * <b>不含 sort/pageNo/pageSize</b>，因此同一筛选下的第 2…N 页共享一次计数。
 *
 * <p>为什么只缓存总数不缓存列表：上架/下架必须立刻对买家可见，records 永远实时；
 * 滞后的只是「共 N 件」这个展示值与分页器页数，{@value #DEFAULT_TTL_SECONDS} 秒对买家无感。
 *
 * <p>失效策略：不主动失效、只靠 TTL（{@code yichen.mall.catalog.count-cache-seconds<=0} 时
 * 完全回到「每次请求都计数」的旧行为，供压测对照）。容量上限防长尾筛选组合把内存撑爆：
 * 超限先清过期项，仍超限整体清空——这些条件组合不值得做 LRU。
 */
@Component
public class CatalogCountCache {

    /** 总数缓存默认时长（秒）。 */
    static final long DEFAULT_TTL_SECONDS = 30L;

    /** 缓存条数上限。 */
    static final int DEFAULT_MAX_SIZE = 512;

    private final long ttlMillis;
    private final int maxSize;
    private final LongSupplier clock;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    @Autowired
    public CatalogCountCache(
            @Value("${yichen.mall.catalog.count-cache-seconds:" + DEFAULT_TTL_SECONDS + "}") long ttlSeconds,
            @Value("${yichen.mall.catalog.count-cache-size:" + DEFAULT_MAX_SIZE + "}") int maxSize) {
        this(ttlSeconds, maxSize, System::currentTimeMillis);
    }

    /** 测试可注入时钟，验证 TTL 过期而不必真的等 30 秒。 */
    CatalogCountCache(long ttlSeconds, int maxSize, LongSupplier clock) {
        this.ttlMillis = ttlSeconds <= 0 ? 0L : ttlSeconds * 1000L;
        this.maxSize = maxSize <= 0 ? DEFAULT_MAX_SIZE : maxSize;
        this.clock = clock;
    }

    /**
     * 取总数：命中且未过期直接返回，否则调 {@code loader} 计算并写入。
     *
     * @param key    筛选条件摘要（由调用方保证含租户）
     * @param loader 真实计数逻辑
     */
    public long total(String key, LongSupplier loader) {
        if (ttlMillis <= 0) {
            return loader.getAsLong();
        }
        long now = clock.getAsLong();
        Entry cached = cache.get(key);
        if (cached != null && now - cached.at() < ttlMillis) {
            return cached.total();
        }
        long total = loader.getAsLong();
        evictIfNecessary(now);
        cache.put(key, new Entry(total, now));
        return total;
    }

    /**
     * 把总数抬高到 {@code total}：只在比缓存里更大时生效并重置计时。
     *
     * <p>用于兜底——取数返回的记录数已经超过缓存总数，说明缓存落后于真实数据（TTL 窗口内
     * 有新上架），此时把缓存纠正到「至少等于已看到的记录数」，避免下一次请求继续返回偏小的总数。
     * 不缓存（TTL 关闭）时什么也不做。
     */
    public void raiseTo(String key, long total) {
        if (ttlMillis <= 0) {
            return;
        }
        long now = clock.getAsLong();
        cache.compute(key, (k, old) -> old != null && old.total() >= total ? old : new Entry(total, now));
    }

    /** 清空缓存，供测试与将来可能的主动失效使用。 */
    public void invalidate() {
        cache.clear();
    }

    /** 当前缓存条数（测试与诊断用）。 */
    public int size() {
        return cache.size();
    }

    /** 超限时先清过期项；仍超限就整体清空，避免长尾条件永久占位。 */
    private void evictIfNecessary(long now) {
        if (cache.size() < maxSize) {
            return;
        }
        Iterator<Map.Entry<String, Entry>> it = cache.entrySet().iterator();
        while (it.hasNext()) {
            Entry entry = it.next().getValue();
            if (now - entry.at() >= ttlMillis) {
                it.remove();
            }
        }
        if (cache.size() >= maxSize) {
            cache.clear();
        }
    }

    private record Entry(long total, long at) {
    }
}
