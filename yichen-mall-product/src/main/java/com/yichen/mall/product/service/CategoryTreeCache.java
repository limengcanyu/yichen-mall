package com.yichen.mall.product.service;

import com.yichen.mall.product.entity.Category;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * 分类树的本地读缓存（M48-3）。
 *
 * <p>为什么要缓存：分类树是全站最热的读接口（压测 {@code GET /api/mall/categories} 3642 次/秒），
 * 而 {@link CategoryService} 每次请求都做一次 {@code pms_category} 全表查询——压测里这条语句
 * 65.8 万次 / 0.46 ms / 累计 302 秒，可分类是几乎不变的主数据，99.999% 的查询返回同一批行。
 *
 * <p><b>为什么缓存「实体列表」而不是「建好的树」</b>：{@code CategoryTreeNode} 是可变对象
 * （{@code setChildren}），缓存共享引用会被下游改动污染；而建树只是几十条数据的内存操作，
 * 成本可忽略。所以这里只缓存查出来的行，每次调用重建树。
 *
 * <p><b>为什么缓存「全量」而不是「启用集合」</b>：买家树（只要 {@code status=1}）与管理端树（全量）
 * 要的是同一批行，缓存全量一份、买家侧在内存里过滤，避免同租户存两份。
 *
 * <p>失效策略：{@code create/update/delete} 后主动 {@link #invalidate()}，单实例下改完立即生效；
 * 跨实例靠 TTL 收敛。{@code yichen.mall.category.tree-cache-seconds<=0} 时完全回到「每次请求都查表」
 * 的旧行为，供压测对照。容量按租户数算，超限先清过期项、仍超限整体清空。
 */
@Component
public class CategoryTreeCache {

    /** 分类缓存默认时长（秒）。分类是主数据，改动频率远低于活动，窗口可比 M48-1/2 宽松。 */
    static final long DEFAULT_TTL_SECONDS = 60L;

    /** 缓存租户数上限。 */
    static final int DEFAULT_MAX_SIZE = 64;

    private final long ttlMillis;
    private final int maxSize;
    private final LongSupplier clock;
    private final Map<Long, Entry> cache = new ConcurrentHashMap<>();

    @Autowired
    public CategoryTreeCache(
            @Value("${yichen.mall.category.tree-cache-seconds:" + DEFAULT_TTL_SECONDS + "}") long ttlSeconds,
            @Value("${yichen.mall.category.tree-cache-size:" + DEFAULT_MAX_SIZE + "}") int maxSize) {
        this(ttlSeconds, maxSize, System::currentTimeMillis);
    }

    /** 测试可注入时钟，验证 TTL 过期而不必真的等 60 秒。 */
    CategoryTreeCache(long ttlSeconds, int maxSize, LongSupplier clock) {
        this.ttlMillis = ttlSeconds <= 0 ? 0L : ttlSeconds * 1000L;
        this.maxSize = maxSize <= 0 ? DEFAULT_MAX_SIZE : maxSize;
        this.clock = clock;
    }

    /**
     * 取当前租户的全部分类（{@code ORDER BY sort, id}，不过滤 {@code status}）。
     *
     * @param tenantId 租户号（一家店一份缓存）
     * @param loader   真实查询逻辑（只在未命中或过期时调用）
     */
    public List<Category> all(long tenantId, Supplier<List<Category>> loader) {
        if (ttlMillis <= 0) {
            return loader.get();
        }
        long now = clock.getAsLong();
        Entry cached = cache.get(tenantId);
        if (cached != null && now - cached.at() < ttlMillis) {
            return cached.categories();
        }
        List<Category> categories = List.copyOf(loader.get());
        evictIfNecessary(now);
        cache.put(tenantId, new Entry(categories, now));
        return categories;
    }

    /** 清空缓存：分类新建/修改/删除后调用，让改动立刻对买家生效（单实例）。 */
    public void invalidate() {
        cache.clear();
    }

    /** 当前缓存的租户条数（测试与诊断用）。 */
    public int size() {
        return cache.size();
    }

    /** 超限时先清过期项；仍超限就整体清空，避免冷租户永久占位。 */
    private void evictIfNecessary(long now) {
        if (cache.size() < maxSize) {
            return;
        }
        Iterator<Map.Entry<Long, Entry>> it = cache.entrySet().iterator();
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

    private record Entry(List<Category> categories, long at) {
    }
}
