package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 盘点差异分析的响应体（M63）：月度趋势 / 商品差异排行 / 单 SKU 差异历史。
 *
 * <p>纯读视图，数据全部由 {@code StocktakeTrendService} 从 M62 的盘点明细现算，
 * 库里没有对应的表或列（见 {@code V44__stocktake_trend_index.sql} 的口径说明）。
 */
public final class StocktakeTrendViews {

    private StocktakeTrendViews() {
    }

    /** 趋势：{@code points} 恒为 {@code months} 个点（空月补零，前端画柱不缺格）。 */
    public record TrendView(
            @Schema(description = "统计月数：3 / 6 / 12", example = "6") int months,
            @Schema(description = "区间起点（含），格式 yyyy-MM-dd", example = "2026-07-01") String from,
            @Schema(description = "区间终点（不含），格式 yyyy-MM-dd", example = "2027-01-01") String to,
            @Schema(description = "按月升序的趋势点") List<Point> points) {
    }

    /** 趋势的一个月：盘盈、盘亏、净差异三者满足 {@code netQty = gainQty - lossQty}。 */
    public record Point(
            @Schema(description = "月份，格式 yyyy-MM", example = "2026-12") String month,
            @Schema(description = "月份显示名", example = "12月") String label,
            @Schema(description = "该月完成单数", example = "2") int finishedCount,
            @Schema(description = "该月涉及 SKU 数（去重）", example = "37") int skuCount,
            @Schema(description = "已盘行数", example = "40") int countedLines,
            @Schema(description = "有差异行数（实盘不同于账面）", example = "5") int diffLines,
            @Schema(description = "盘盈件数", example = "9") long gainQty,
            @Schema(description = "盘亏件数", example = "14") long lossQty,
            @Schema(description = "净差异 = 盘盈 − 盘亏", example = "-5") long netQty) {
    }

    /** 排行：只列该方向有量的 SKU，同量按 {@code skuId} 升序兜底。 */
    public record RankingView(
            @Schema(description = "统计月数：3 / 6 / 12", example = "6") int months,
            @Schema(description = "排行方向：loss 盘亏 / gain 盘盈", example = "loss") String direction,
            @Schema(description = "取前 N 条", example = "10") int limit,
            @Schema(description = "排行行（按差异量降序）") List<Ranking> items) {
    }

    /** 排行一行。 */
    public record Ranking(
            @Schema(description = "SKU ID", example = "1000") Long skuId,
            @Schema(description = "SKU 编码（当前主数据，缺失回退快照）", example = "SP000100-1000") String skuNo,
            @Schema(description = "SKU 名称", example = "星辰 X1 曜石黑 128G") String skuName,
            @Schema(description = "商品名称", example = "星辰 X1") String spuName,
            @Schema(description = "区间内被盘次数（有结论的单数）", example = "3") int times,
            @Schema(description = "累计盘盈件数", example = "0") long gainQty,
            @Schema(description = "累计盘亏件数", example = "11") long lossQty,
            @Schema(description = "累计净差异", example = "-11") long netQty,
            @Schema(description = "最近一次差异", example = "-2") int lastDiff,
            @Schema(description = "最近一次完成时间") LocalDateTime lastFinishedAt) {
    }

    /** 单 SKU 差异历史：{@code points} 按完成时间倒序；SKU 不存在时点集为空、名称全 null。 */
    public record SkuHistoryView(
            @Schema(description = "SKU ID", example = "1000") Long skuId,
            @Schema(description = "SKU 编码快照（取最近一次）", example = "SP000100-1000") String skuNo,
            @Schema(description = "SKU 名称快照（取最近一次）", example = "星辰 X1 曜石黑 128G") String skuName,
            @Schema(description = "商品名称快照（取最近一次）", example = "星辰 X1") String spuName,
            @Schema(description = "差异历史点，按完成时间倒序") List<HistoryPoint> points) {
    }

    /** 历史点：一张已完成单里该 SKU 的一次盘点。 */
    public record HistoryPoint(
            @Schema(description = "盘点单 ID", example = "2") Long stocktakeId,
            @Schema(description = "盘点单号", example = "PC20261226000002") String stocktakeNo,
            @Schema(description = "完成时间") LocalDateTime finishedAt,
            @Schema(description = "账面快照件数", example = "117") int bookQty,
            @Schema(description = "实盘件数", example = "115") int countedQty,
            @Schema(description = "差异 = 实盘 − 账面", example = "-2") int diffQty) {
    }
}
