package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 盘点点差解释的响应体（M65，纯读）。
 *
 * <p>把「一张盘点单从生成快照到此刻」的库存流水摊开，回答仓管那句
 * 「单子上差异是 0，为什么现在库存少了 5 件」：
 *
 * <pre>
 * currentStock = bookQty + sumChange + unexplainedQty
 * </pre>
 *
 * <p>差额 <b>不修正、不回填</b>：{@code pms_stock_log} 是旁路（写失败只 warn），
 * 差额就是「没有流水能解释的那部分」，如实露出来才有排查价值。
 * {@code lockedQty} 单列展示、<b>不进恒等式</b>（下单锁定时 {@code change −n / locked +n}，
 * 加进去就重复计算）。
 */
public final class StocktakeGapViews {

    private StocktakeGapViews() {
    }

    /** 分组一行：类型 + 文案 + 笔数 + 增减件数。 */
    public record GapBucket(
            @Schema(description = "流水类型 1~9", example = "2") Integer type,
            @Schema(description = "类型文案（取 StockLogType.label）", example = "支付扣减") String label,
            @Schema(description = "笔数", example = "3") Long lineCount,
            @Schema(description = "可用库存增量合计（有符号）", example = "-5") Long qty) {
    }

    /** 明细行级的点差解释。 */
    public record GapRow(
            @Schema(description = "明细行 ID", example = "12") Long itemId,
            @Schema(description = "SKU ID", example = "1000") Long skuId,
            @Schema(description = "SKU 编码（快照）", example = "SP000100-1000") String skuNo,
            @Schema(description = "SKU 名称（快照）") String skuName,
            @Schema(description = "商品名称（快照）") String spuName,
            @Schema(description = "账面快照（生成时的 stock）", example = "50") Integer bookQty,
            @Schema(description = "实盘件数，null = 未盘", example = "50") Integer countedQty,
            @Schema(description = "差异 = 实盘 − 账面，未盘为 null", example = "0") Integer diffQty,
            @Schema(description = "当前可用库存（实时），SKU 已删为 null", example = "45") Integer currentStock,
            @Schema(description = "按类型分组的期间变动；qty 升序（最亏的在前）") List<GapBucket> buckets,
            @Schema(description = "期间可用库存增量合计", example = "-5") Long sumChange,
            @Schema(description = "期间锁定库存增量合计（单列，不进恒等式）", example = "0") Long sumLocked,
            @Schema(description = "差额 = 当前 − 账面 − 期间变动；为 0 表示已对平，SKU 已删为 null", example = "0")
            Long unexplainedQty) {
    }

    /** 整单点差解释。 */
    public record GapView(
            @Schema(description = "盘点单 ID") Long stocktakeId,
            @Schema(description = "盘点单号") String stocktakeNo,
            @Schema(description = "盘点名称") String name,
            @Schema(description = "1 盘点中 2 待审核 3 已完成 4 已取消") Integer status,
            @Schema(description = "状态文案") String statusLabel,
            @Schema(description = "区间起点 = 生成时刻（账面快照时点）") LocalDateTime startedAt,
            @Schema(description = "查询时刻：上方数字都是「截至这一刻」") LocalDateTime asOf,
            @Schema(description = "明细行；超过 500 行只返回前 500 行并置 truncated") List<GapRow> rows,
            @Schema(description = "该单明细超过 500 行时为 true（只展示前 500 行）") boolean truncated) {
    }

    /** 期间流水一行。 */
    public record LogRow(
            @Schema(description = "流水 ID", example = "9001") Long id,
            @Schema(description = "流水类型 1~9", example = "2") Integer changeType,
            @Schema(description = "类型文案", example = "支付扣减") String changeTypeLabel,
            @Schema(description = "可用库存增量（有符号）", example = "-1") Integer changeQty,
            @Schema(description = "锁定库存增量（有符号）", example = "-1") Integer lockedQty,
            @Schema(description = "变更后可用库存，可空", example = "45") Integer stockAfter,
            @Schema(description = "变更后锁定库存，可空", example = "0") Integer lockedStockAfter,
            @Schema(description = "关联订单号 / 盘点单号") String orderNo,
            @Schema(description = "操作人") String operator,
            @Schema(description = "备注") String remark,
            @Schema(description = "发生时间") LocalDateTime createdAt) {
    }

    /** 单行期间流水（时间正序，最近 N 条）。 */
    public record LogView(
            @Schema(description = "明细行 ID") Long itemId,
            @Schema(description = "SKU ID") Long skuId,
            @Schema(description = "SKU 编码（快照）") String skuNo,
            @Schema(description = "SKU 名称（快照）") String skuName,
            @Schema(description = "区间起点 = 生成时刻") LocalDateTime startedAt,
            @Schema(description = "查询时刻") LocalDateTime asOf,
            @Schema(description = "期间流水（时间正序）") List<LogRow> rows,
            @Schema(description = "还有更早的流水未返回（只取最近 N 条）") boolean truncated) {
    }
}
