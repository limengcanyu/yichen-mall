package com.yichen.mall.product.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.StocktakeGapRows;
import com.yichen.mall.product.dto.StocktakeGapViews;
import com.yichen.mall.product.dto.StocktakeViews;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Stocktake;
import com.yichen.mall.product.entity.StocktakeItem;
import com.yichen.mall.product.enums.StockLogType;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.StockLogMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 盘点点差解释（M65，纯读）。
 *
 * <p>M62 确认时按差异量 DELTA 调库存（不是 SET 到实盘），于是「账面 50 / 实盘 50 / 差异 0」
 * 的单子，商品此刻可能是 45——期间卖掉了 5 件。本服务把「生成快照 → 此刻」的库存流水
 * 按类型摊开，让那个孤零零的 {@code currentStock} 有材料可解释。
 *
 * <p>四条硬口径：
 * <ol>
 *   <li><b>几个概念必须分清</b>：差异量 = {@code counted − book}（数错了多少）；
 *       点差 = {@code current − book}（期间卖了多少 / 补了多少）。两者不是一回事；</li>
 *   <li><b>恒等式</b>：{@code current = book + Σchange + unexplained}。差额
 *       <b>不修正、不回填</b>——流水是旁路（写失败只 warn），差额如实露出来才有排查价值，
 *       补流水等于伪造审计线索；</li>
 *   <li><b>锁定增量不进恒等式</b>：下单锁定时 {@code change −n / locked +n} 是同一笔的两条腿，
 *       把 {@code locked_qty} 加进等式就重复计算，它只单列展示；</li>
 *   <li><b>纯读、无事务、无缓存</b>：加缓存会让「刚卖出一单不出现在点差里」成为新坑
 *       （同 M63/M64 结论）。所有状态都可看：取消只是单据作废，库存变动照旧发生。</li>
 * </ol>
 */
@Service
public class StocktakeGapService {

    /** 整单最多解释的明细行数（真实大库按分类分批盘，超过只返回前 N 行并置 truncated）。 */
    static final int MAX_ROWS = 500;

    /** 流水明细默认与上限条数：取最近 N 条（排查关心「最近发生了什么」，不是「最早」）。 */
    static final int DEFAULT_LIMIT = 100;

    static final int MAX_LIMIT = 200;

    /** 只认这几档，其他（含非数字）回落 {@link #DEFAULT_LIMIT}；不允许无上限。 */
    private static final int[] LIMITS = {20, 50, 100, 200};

    private final StocktakeService stocktakeService;

    private final StockLogMapper stockLogMapper;

    private final SkuMapper skuMapper;

    public StocktakeGapService(StocktakeService stocktakeService,
                               StockLogMapper stockLogMapper,
                               SkuMapper skuMapper) {
        this.stocktakeService = stocktakeService;
        this.stockLogMapper = stockLogMapper;
        this.skuMapper = skuMapper;
    }

    /** 整单点差解释：逐明细行的期间变动分组 + 恒等式差额。 */
    public StocktakeGapViews.GapView gaps(Long id) {
        Stocktake entity = stocktakeService.require(id);
        List<StocktakeItem> items = stocktakeService.itemsOf(id);
        boolean truncated = items.size() > MAX_ROWS;
        List<StocktakeItem> visible = truncated ? items.subList(0, MAX_ROWS) : items;
        LocalDateTime from = fromOf(entity);
        LocalDateTime to = LocalDateTime.now();
        Map<Long, SkuBuckets> bucketsBySku = bucketsOf(visible, from, to);
        Map<Long, Integer> stockById = currentStockOf(visible);
        List<StocktakeGapViews.GapRow> rows = new ArrayList<>(visible.size());
        for (StocktakeItem item : visible) {
            rows.add(rowOf(item, bucketsBySku.get(item.getSkuId()), stockById.get(item.getSkuId())));
        }
        return new StocktakeGapViews.GapView(entity.getId(), entity.getStocktakeNo(), entity.getName(),
                entity.getStatus(), StocktakeViews.labelOf(entity.getStatus()), from, to, rows, truncated);
    }

    /** 单行期间流水：最近 {@code limit} 条，服务层翻成正序。 */
    public StocktakeGapViews.LogView logs(Long id, Long itemId, Integer limit) {
        Stocktake entity = stocktakeService.require(id);
        StocktakeItem item = stocktakeService.itemsOf(id).stream()
                .filter(row -> Objects.equals(row.getId(), itemId))
                .findFirst()
                .orElseThrow(() -> new BizException("盘点明细不存在：" + itemId));
        int size = normalizeLimit(limit);
        LocalDateTime from = fromOf(entity);
        LocalDateTime to = LocalDateTime.now();
        // 多取一条判「还有更早的」，不额外 count
        List<StocktakeGapRows.GapLogRow> raw = stockLogMapper.gapLogs(item.getSkuId(), from, to, size + 1);
        boolean truncated = raw.size() > size;
        List<StocktakeGapRows.GapLogRow> picked = truncated ? raw.subList(0, size) : raw;
        List<StocktakeGapViews.LogRow> rows = new ArrayList<>(picked.size());
        for (int i = picked.size() - 1; i >= 0; i--) {
            rows.add(logOf(picked.get(i)));
        }
        return new StocktakeGapViews.LogView(item.getId(), item.getSkuId(), item.getSkuNo(),
                item.getSkuName(), from, to, rows, truncated);
    }

    // ---------------------------------------------------------------- 内部

    /**
     * 一个 SKU 的分组结果：分桶（含每类件数）+ 锁定增量合计。
     *
     * <p>锁定合计单独累计：{@code locked_qty} 不进恒等式，但要在界面上单列，
     * 所以它不能混进 {@code GapBucket.qty}，也不能丢。
     */
    private record SkuBuckets(List<StocktakeGapViews.GapBucket> buckets, long sumLocked) {
    }

    /**
     * 区间起点 = 单据 {@code started_at}（与账面快照同一事务时点）；
     * 历史脏数据为空时退回 {@code created_at}，再空就取此刻（区间为空，差额即全程点差）。
     */
    private static LocalDateTime fromOf(Stocktake entity) {
        if (entity.getStartedAt() != null) {
            return entity.getStartedAt();
        }
        if (entity.getCreatedAt() != null) {
            return entity.getCreatedAt();
        }
        return LocalDateTime.now();
    }

    /** 一次 IN 查完整单所有 SKU 的分组，按 SKU 归堆；空单不发查询。 */
    private Map<Long, SkuBuckets> bucketsOf(List<StocktakeItem> items, LocalDateTime from,
                                            LocalDateTime to) {
        List<Long> skuIds = skuIdsOf(items);
        if (skuIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<StocktakeGapViews.GapBucket>> grouped = new HashMap<>();
        Map<Long, Long> locked = new HashMap<>();
        for (StocktakeGapRows.GapTypeBucket bucket : stockLogMapper.gapBuckets(skuIds, from, to)) {
            grouped.computeIfAbsent(bucket.skuId(), key -> new ArrayList<>())
                    .add(new StocktakeGapViews.GapBucket(bucket.logType(),
                            StockLogType.labelOf(bucket.logType()), bucket.lineCount(), bucket.qty()));
            locked.merge(bucket.skuId(), bucket.lockedQty() == null ? 0 : bucket.lockedQty(), Long::sum);
        }
        Map<Long, SkuBuckets> result = new HashMap<>();
        for (Map.Entry<Long, List<StocktakeGapViews.GapBucket>> entry : grouped.entrySet()) {
            List<StocktakeGapViews.GapBucket> buckets = entry.getValue();
            // 最亏的在前：qty 升序 → type 升序（同量稳定）
            buckets.sort(Comparator.comparing(StocktakeGapViews.GapBucket::qty)
                    .thenComparing(StocktakeGapViews.GapBucket::type));
            result.put(entry.getKey(), new SkuBuckets(List.copyOf(buckets),
                    locked.getOrDefault(entry.getKey(), 0L)));
        }
        return result;
    }

    private StocktakeGapViews.GapRow rowOf(StocktakeItem item, SkuBuckets skuBuckets,
                                           Integer currentStock) {
        List<StocktakeGapViews.GapBucket> buckets =
                skuBuckets == null ? List.of() : skuBuckets.buckets();
        long sumChange = 0;
        for (StocktakeGapViews.GapBucket bucket : buckets) {
            sumChange += bucket.qty() == null ? 0 : bucket.qty();
        }
        long sumLocked = skuBuckets == null ? 0 : skuBuckets.sumLocked();
        int book = item.getBookQty() == null ? 0 : item.getBookQty();
        Integer counted = item.getCountedQty();
        Long unexplained = currentStock == null ? null : (long) currentStock - book - sumChange;
        return new StocktakeGapViews.GapRow(item.getId(), item.getSkuId(), item.getSkuNo(),
                item.getSkuName(), item.getSpuName(), book, counted,
                counted == null ? null : counted - book, currentStock, buckets, sumChange, sumLocked,
                unexplained);
    }

    private Map<Long, Integer> currentStockOf(Collection<StocktakeItem> items) {
        List<Long> skuIds = skuIdsOf(items);
        if (skuIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Integer> stock = new HashMap<>();
        for (Sku sku : skuMapper.selectBatchIds(skuIds)) {
            stock.put(sku.getId(), sku.getStock() == null ? 0 : sku.getStock());
        }
        return stock;
    }

    private static List<Long> skuIdsOf(Collection<StocktakeItem> items) {
        return items.stream().map(StocktakeItem::getSkuId).filter(Objects::nonNull).distinct().toList();
    }

    private static StocktakeGapViews.LogRow logOf(StocktakeGapRows.GapLogRow row) {
        return new StocktakeGapViews.LogRow(row.id(), row.changeType(),
                StockLogType.labelOf(row.changeType()), row.changeQty(), row.lockedQty(),
                row.stockAfter(), row.lockedStockAfter(), row.orderNo(), row.operator(),
                row.remark(), row.createdAt());
    }

    /** 只认 20/50/100/200，其他（含 null / 非正数）回落默认 100。 */
    static int normalizeLimit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        for (int allowed : LIMITS) {
            if (allowed == limit) {
                return allowed;
            }
        }
        return DEFAULT_LIMIT;
    }
}
