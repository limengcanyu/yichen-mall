package com.yichen.mall.product.service;

import com.yichen.mall.product.entity.FlashSale;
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
 * 限时折扣「启用活动」的本地读缓存（M48-2）。
 *
 * <p>为什么要缓存：{@link FlashSaleService} 是单品促销价的唯一取价入口（列表、详情、购物车、试算、下单
 * 全走它），而它每次取价都要先查一遍 {@code mkt_flash_sale}——压测里这是全站调用量最大的语句
 * （v0.40.0 465,330 次 / 374 秒，v0.41.0 只压 list 仍 228,748 次 / 119 秒），可这张表只有个位数行，
 * 绝大多数查询返回同一批数据。
 *
 * <p><b>为什么缓存「启用集合」而不是「当前生效集合」</b>：生效集合带时间窗，缓存 30 秒会让活动到点
 * 开始/结束时价格边界滞后——结束时多让利是资损，开始时没生效是投诉。缓存启用集合则把时间窗判定
 * 放到内存里按请求时刻现算，精度不变，只滞后运营的启停与编辑；而启停/编辑走 {@link #invalidate()}
 * 主动失效，单实例下立即生效。
 *
 * <p>失效策略：写路径主动 {@code invalidate()}（跨实例靠 TTL 收敛）；
 * {@code yichen.mall.flash-sale.cache-seconds<=0} 时完全回到「每次取价都查活动表」的旧行为，供压测对照。
 * 容量按租户数算（一家店一份），超限先清过期项、仍超限整体清空。
 */
@Component
public class FlashSaleCache {

    /** 启用活动缓存默认时长（秒）。 */
    static final long DEFAULT_TTL_SECONDS = 30L;

    /** 缓存租户数上限。 */
    static final int DEFAULT_MAX_SIZE = 64;

    private final long ttlMillis;
    private final int maxSize;
    private final LongSupplier clock;
    private final Map<Long, Entry> cache = new ConcurrentHashMap<>();

    @Autowired
    public FlashSaleCache(
            @Value("${yichen.mall.flash-sale.cache-seconds:" + DEFAULT_TTL_SECONDS + "}") long ttlSeconds,
            @Value("${yichen.mall.flash-sale.cache-size:" + DEFAULT_MAX_SIZE + "}") int maxSize) {
        this(ttlSeconds, maxSize, System::currentTimeMillis);
    }

    /** 测试可注入时钟，验证 TTL 过期而不必真的等 30 秒。 */
    FlashSaleCache(long ttlSeconds, int maxSize, LongSupplier clock) {
        this.ttlMillis = ttlSeconds <= 0 ? 0L : ttlSeconds * 1000L;
        this.maxSize = maxSize <= 0 ? DEFAULT_MAX_SIZE : maxSize;
        this.clock = clock;
    }

    /**
     * 取当前租户的启用活动（{@code enabled=1}，按 {@code sort_no, id} 排序）。
     *
     * <p>返回的是**启用集合**，不是生效集合——时间窗由调用方按请求时刻过滤。
     *
     * @param tenantId 租户号（一家店一份缓存）
     * @param loader   真实查询逻辑（只在未命中或过期时调用）
     */
    public List<FlashSale> enabled(long tenantId, Supplier<List<FlashSale>> loader) {
        if (ttlMillis <= 0) {
            return loader.get();
        }
        long now = clock.getAsLong();
        Entry cached = cache.get(tenantId);
        if (cached != null && now - cached.at() < ttlMillis) {
            return cached.sales();
        }
        List<FlashSale> sales = List.copyOf(loader.get());
        evictIfNecessary(now);
        cache.put(tenantId, new Entry(sales, now));
        return sales;
    }

    /** 清空缓存：活动新建/编辑/启停后调用，让改动立刻对买家生效（单实例）。 */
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

    private record Entry(List<FlashSale> sales, long at) {
    }
}
