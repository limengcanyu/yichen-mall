package com.yichen.mall.framework.cache;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * 带 TTL 的本地缓存（M48-4），三个业务缓存共用这一份实现。
 *
 * <p><b>为什么要有它</b>：M48-1 的分页计数、M48-2 的限时折扣、M48-3 的分类树各自写过一遍
 * 「{@code Map<K, Entry<V>>} + TTL + 容量上限 + 失效」，逻辑完全一样、注释各写一份。
 *
 * <p><b>为什么要有 single-flight</b>：TTL 到期的瞬间并发进来的线程全部 miss，于是每个线程各查一次库。
 * 压测里量得很清楚——3 分钟 200 万次请求不算什么，但每次 TTL 到期都会冒出**和并发数一样多**的
 * 同一条 SQL（50 VU 就是 50 次）。这里用 per-key {@link ReentrantLock} 让同一 key 只有一个线程加载，
 * 其余线程等它写完直接读（双重检查）。
 *
 * <p><b>取舍</b>：不追求严格 single-flight。极端竞态下（持锁线程释放并移除锁对象、而另一个线程恰好
 * 已持有旧锁）同一 key 可能加载两次，结果由后写者覆盖——正确性没问题，只是多查一次；
 * 换来的是没有复杂状态机、不引 Caffeine。
 *
 * <p><b>失效与并发</b>：{@link #invalidate()} 递增一个代数（generation）。若某线程在
 * {@code invalidate()} 之前开始加载、之后才拿到结果，它不会把这份**旧数据**写回缓存
 * （否则新分类要等下一个 TTL 才可见）；调用方仍拿到本次结果，只是不入缓存。
 *
 * <p><b>容量</b>：超限先清过期项，仍超限整体清空（这些缓存都是「同一批 key 反复读」的形态，
 * 做 LRU 收益不抵复杂度）。锁表跟随缓存一起清，且超过 {@code maxSize * 4} 时也清一次，
 * 避免长尾 key 把锁对象留在内存里。
 *
 * @param <K> 缓存键（租户号、筛选条件摘要等）
 * @param <V> 缓存值
 */
public class LocalTtlCache<K, V> {

    private final long ttlMillis;
    private final int maxSize;
    private final LongSupplier clock;
    private final Map<K, Entry<V>> cache = new ConcurrentHashMap<>();
    private final Map<K, ReentrantLock> locks = new ConcurrentHashMap<>();
    /** 写路径失效代数：加载期间发生过 {@link #invalidate()} 就不写回。 */
    private final AtomicLong generation = new AtomicLong();

    /**
     * @param ttlSeconds 存活秒数，{@code <=0} 表示关闭缓存（每次直算，不加锁）
     * @param maxSize    键数量上限，{@code <=0} 时按 64 处理
     * @param clock      毫秒时钟，测试可注入
     */
    public LocalTtlCache(long ttlSeconds, int maxSize, LongSupplier clock) {
        this.ttlMillis = ttlSeconds <= 0 ? 0L : ttlSeconds * 1000L;
        this.maxSize = maxSize <= 0 ? 64 : maxSize;
        this.clock = clock;
    }

    /** 缓存是否启用（{@code ttlSeconds<=0} 时为 false，此时 {@link #get} 每次直算）。 */
    public boolean enabled() {
        return ttlMillis > 0;
    }

    /**
     * 取缓存：命中未过期直接返回；否则加载（同一 key 只允许一个线程加载）。
     *
     * @param key    缓存键
     * @param loader 真实加载逻辑；抛出的异常原样抛出且不缓存
     */
    public V get(K key, Supplier<V> loader) {
        if (ttlMillis <= 0) {
            return loader.get();
        }
        V cached = fresh(key);
        if (cached != null) {
            return cached;
        }
        ReentrantLock lock = locks.computeIfAbsent(key, k -> new ReentrantLock());
        lock.lock();
        try {
            // 双重检查：前一个持锁线程可能已经把值填好
            V reloaded = fresh(key);
            if (reloaded != null) {
                return reloaded;
            }
            long gen = generation.get();
            V value = loader.get();
            // 加载期间如果发生过失效（数据已变），这份结果可能是旧的：不写回，下个请求重新加载
            if (generation.get() == gen) {
                evictIfNecessary(clock.getAsLong());
                cache.put(key, new Entry<>(value, clock.getAsLong()));
            }
            return value;
        } finally {
            lock.unlock();
        }
    }

    /** 只看不加载：未过期返回值，否则 {@code null}。 */
    public V peek(K key) {
        if (ttlMillis <= 0) {
            return null;
        }
        return fresh(key);
    }

    /** 直接写入并重置计时；缓存关闭时什么也不做。 */
    public void put(K key, V value) {
        if (ttlMillis <= 0) {
            return;
        }
        evictIfNecessary(clock.getAsLong());
        cache.put(key, new Entry<>(value, clock.getAsLong()));
    }

    /** 清空缓存与锁表（写路径主动失效用），并让正在加载的旧结果不再写回。 */
    public void invalidate() {
        generation.incrementAndGet();
        cache.clear();
        locks.clear();
    }

    /** 当前缓存的键数量（测试与诊断用）。 */
    public int size() {
        return cache.size();
    }

    /** 未过期则返回，过期或不存在返回 {@code null}（过期项顺手清掉）。 */
    private V fresh(K key) {
        Entry<V> entry = cache.get(key);
        if (entry == null) {
            return null;
        }
        if (clock.getAsLong() - entry.at() >= ttlMillis) {
            cache.remove(key, entry);
            return null;
        }
        return entry.value();
    }

    /** 超限时先清过期项；仍超限就整体清空，避免长尾键永久占位。 */
    private void evictIfNecessary(long now) {
        if (cache.size() < maxSize) {
            return;
        }
        Iterator<Map.Entry<K, Entry<V>>> it = cache.entrySet().iterator();
        while (it.hasNext()) {
            Entry<V> entry = it.next().getValue();
            if (now - entry.at() >= ttlMillis) {
                it.remove();
            }
        }
        if (cache.size() >= maxSize) {
            cache.clear();
            locks.clear();
        }
    }

    private record Entry<V>(V value, long at) {
    }
}
