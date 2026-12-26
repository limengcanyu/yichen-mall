package com.yichen.mall.product.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.StocktakeTrendRows;
import com.yichen.mall.product.dto.StocktakeTrendViews;
import com.yichen.mall.product.mapper.StocktakeItemMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 盘点差异分析（M63）：月度趋势 / 商品差异排行 / 单 SKU 差异历史。
 *
 * <p>纯读服务，<b>零建表、零改口径</b>——所有数字都从 M62 的 {@code pms_stocktake(_item)} 现算，
 * 与 {@code StocktakeService#summary} 共用同一套计入条件（{@code status=3} +
 * {@code counted_qty IS NOT NULL} + 按 {@code finished_at} 归集 + 差异现算）。
 *
 * <p>不注入任何写侧组件（{@code SkuStockService} / 单据 Mapper 的写方法）：分析读路径出问题
 * 不能影响盘点本身；也不加缓存——数据量级是「每月几张单」，加缓存就要处理「新单确认后图不更新」。
 */
@Service
public class StocktakeTrendService {

    /** 只认 3 / 6 / 12 个月（同 M26 {@code DashboardRange} 的「非法回落」范式，不报错）。 */
    static final int DEFAULT_MONTHS = 6;

    static final int DEFAULT_LIMIT = 10;

    static final int MAX_LIMIT = 20;

    private static final String DIRECTION_LOSS = "loss";

    private static final String DIRECTION_GAIN = "gain";

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");

    private final StocktakeItemMapper itemMapper;

    public StocktakeTrendService(StocktakeItemMapper itemMapper) {
        this.itemMapper = itemMapper;
    }

    /** 月度趋势：{@code points} 恒为 {@code months} 个点（空月补零，前端画柱不缺格）。 */
    public StocktakeTrendViews.TrendView trend(Integer months) {
        StocktakeTrendRange range = StocktakeTrendRange.of(normalizeMonths(months));
        Map<String, StocktakeTrendRows.MonthBucket> byMonth = new HashMap<>();
        for (StocktakeTrendRows.MonthBucket bucket : itemMapper.monthBuckets(range.from(), range.to())) {
            if (bucket.month() != null) {
                byMonth.put(bucket.month(), bucket);
            }
        }
        List<StocktakeTrendViews.Point> points = new ArrayList<>();
        for (String month : range.monthKeys()) {
            StocktakeTrendRows.MonthBucket bucket = byMonth.get(month);
            long gain = bucket == null ? 0L : longOf(bucket.gainQty());
            long loss = bucket == null ? 0L : longOf(bucket.lossQty());
            points.add(new StocktakeTrendViews.Point(
                    month,
                    labelOf(month),
                    bucket == null ? 0 : intOf(bucket.finishedCount()),
                    bucket == null ? 0 : intOf(bucket.skuCount()),
                    bucket == null ? 0 : intOf(bucket.countedLines()),
                    bucket == null ? 0 : intOf(bucket.diffLines()),
                    gain,
                    loss,
                    gain - loss));
        }
        return new StocktakeTrendViews.TrendView(range.months(), range.fromDate(), range.toDate(), points);
    }

    /** 商品差异排行：方向只认 loss / gain（其他回落 loss），条数 1~20。 */
    public StocktakeTrendViews.RankingView skuRanking(Integer months, String direction, Integer limit) {
        StocktakeTrendRange range = StocktakeTrendRange.of(normalizeMonths(months));
        String dir = DIRECTION_GAIN.equalsIgnoreCase(direction) ? DIRECTION_GAIN : DIRECTION_LOSS;
        int size = normalizeLimit(limit);
        List<StocktakeTrendRows.RankingRow> rows =
                itemMapper.skuRanking(range.from(), range.to(), dir, size);
        Map<Long, StocktakeTrendRows.RecentRow> recent = new HashMap<>();
        if (!rows.isEmpty()) {
            List<Long> skuIds = new ArrayList<>(rows.size());
            for (StocktakeTrendRows.RankingRow row : rows) {
                skuIds.add(row.skuId());
            }
            // 查询已按 SKU + 完成时间倒序，首个即最近一次（不依赖窗口函数，见 Mapper 注释）。
            for (StocktakeTrendRows.RecentRow row
                    : itemMapper.skuRecentDiffs(skuIds, range.from(), range.to())) {
                recent.putIfAbsent(row.skuId(), row);
            }
        }
        List<StocktakeTrendViews.Ranking> items = new ArrayList<>(rows.size());
        for (StocktakeTrendRows.RankingRow row : rows) {
            long gain = longOf(row.gainQty());
            long loss = longOf(row.lossQty());
            StocktakeTrendRows.RecentRow last = recent.get(row.skuId());
            items.add(new StocktakeTrendViews.Ranking(
                    row.skuId(),
                    row.skuNo(),
                    row.skuName(),
                    row.spuName(),
                    intOf(row.times()),
                    gain,
                    loss,
                    gain - loss,
                    last == null ? 0 : intOf(last.diff()),
                    row.lastFinishedAt()));
        }
        return new StocktakeTrendViews.RankingView(range.months(), dir, size, items);
    }

    /** 单 SKU 差异历史：按完成时间倒序；SKU 不存在（或已删除）返回空点集而不是报错。 */
    public StocktakeTrendViews.SkuHistoryView skuHistory(Long skuId, Integer months) {
        if (skuId == null || skuId <= 0) {
            throw new BizException("请指定 SKU");
        }
        StocktakeTrendRange range = StocktakeTrendRange.of(normalizeMonths(months));
        List<StocktakeTrendRows.HistoryRow> rows = itemMapper.skuHistory(skuId, range.from(), range.to());
        String skuNo = rows.isEmpty() ? null : rows.get(0).skuNo();
        String skuName = rows.isEmpty() ? null : rows.get(0).skuName();
        String spuName = rows.isEmpty() ? null : rows.get(0).spuName();
        List<StocktakeTrendViews.HistoryPoint> points = new ArrayList<>(rows.size());
        for (StocktakeTrendRows.HistoryRow row : rows) {
            points.add(new StocktakeTrendViews.HistoryPoint(
                    row.stocktakeId(),
                    row.stocktakeNo(),
                    row.finishedAt(),
                    intOf(row.bookQty()),
                    intOf(row.countedQty()),
                    intOf(row.diffQty())));
        }
        return new StocktakeTrendViews.SkuHistoryView(skuId, skuNo, skuName, spuName, points);
    }

    // ---------------------------------------------------------------- 内部

    /** 月数归一：只认 3 / 6 / 12，其他值（含 null）回落 6。 */
    static int normalizeMonths(Integer months) {
        if (months == null) {
            return DEFAULT_MONTHS;
        }
        return switch (months) {
            case 3, 6, 12 -> months;
            default -> DEFAULT_MONTHS;
        };
    }

    /** 条数归一：null 取默认 10；越界直接拒绝（不静默截断——用户以为拿了 50 条却只有 20 条更难查）。 */
    static int normalizeLimit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new BizException("排行条数只能是 1~20 条");
        }
        return limit;
    }

    /** 月份显示名：{@code 2026-07 → 7月}（区间内月份不重复，故不需要带年份）。 */
    static String labelOf(String month) {
        return Integer.parseInt(month.substring(5)) + "月";
    }

    private static int intOf(Integer value) {
        return value == null ? 0 : value;
    }

    private static long longOf(Long value) {
        return value == null ? 0L : value;
    }

    /**
     * 统计区间：{@code months} 个自然月，左闭右开 {@code [from, to)}。
     *
     * <p>起点是「本月首日往前推 months−1 个月」的 1 日 00:00，终点是「下月 1 日」00:00：
     * 月末最后一天 23:59:59 的单不会掉出，下月 1 日 00:00 的单不会误入（同 {@code DashboardRange}）。
     */
    record StocktakeTrendRange(int months, LocalDate startMonth, LocalDate endExclusive,
                               LocalDateTime from, LocalDateTime to) {

        static StocktakeTrendRange of(int months) {
            LocalDate firstOfThisMonth = LocalDate.now().withDayOfMonth(1);
            LocalDate start = firstOfThisMonth.minusMonths(months - 1L);
            LocalDate end = firstOfThisMonth.plusMonths(1);
            return new StocktakeTrendRange(months, start, end, start.atStartOfDay(), end.atStartOfDay());
        }

        String fromDate() {
            return startMonth.toString();
        }

        String toDate() {
            return endExclusive.toString();
        }

        /** 月份键序列（升序，长度恒等于 {@code months}）。 */
        List<String> monthKeys() {
            List<String> keys = new ArrayList<>(months);
            LocalDate cursor = startMonth;
            for (int i = 0; i < months; i++) {
                keys.add(cursor.format(MONTH));
                cursor = cursor.plusMonths(1);
            }
            return keys;
        }
    }
}
