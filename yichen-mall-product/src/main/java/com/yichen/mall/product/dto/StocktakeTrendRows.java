package com.yichen.mall.product.dto;

import java.time.LocalDateTime;

/**
 * 盘点差异分析的三条查询行类型（M63）。
 *
 * <p>record 走<b>位置映射</b>（不认 {@code AS} 别名），构造器参数顺序必须与 SQL 列顺序一致，
 * 同 {@link StocktakeCounts}。
 *
 * <p>三份视图共用一套计入条件：{@code t.status = 3} + {@code i.counted_qty IS NOT NULL} +
 * {@code deleted = 0} + 按 {@code t.finished_at} 归集。改口径必须三处同改（e2e 交叉断言兜底）。
 */
public final class StocktakeTrendRows {

    private StocktakeTrendRows() {
    }

    /** 月度趋势分桶：一条 SQL 按 {@code DATE_FORMAT(finished_at, '%Y-%m')} 聚合出的一个月。 */
    public record MonthBucket(
            String month,
            Integer finishedCount,
            Integer skuCount,
            Integer countedLines,
            Integer diffLines,
            Long gainQty,
            Long lossQty) {
    }

    /** 商品差异排行的一行：区间内按 SKU 聚合，名称优先取当前主数据、缺失回退明细快照。 */
    public record RankingRow(
            Long skuId,
            String skuNo,
            String skuName,
            String spuName,
            Integer times,
            Long gainQty,
            Long lossQty,
            LocalDateTime lastFinishedAt) {
    }

    /** 排行「最近一次差异」的一行：调用方按 {@code skuId} 取首行（查询已按时间倒序）。 */
    public record RecentRow(
            Long skuId,
            Integer diff,
            LocalDateTime finishedAt) {
    }

    /** 单 SKU 差异历史的一行：一张已完成单里该 SKU 的账面 / 实盘 / 差异。 */
    public record HistoryRow(
            Long stocktakeId,
            String stocktakeNo,
            LocalDateTime finishedAt,
            String skuNo,
            String skuName,
            String spuName,
            Integer bookQty,
            Integer countedQty,
            Integer diffQty) {
    }
}
