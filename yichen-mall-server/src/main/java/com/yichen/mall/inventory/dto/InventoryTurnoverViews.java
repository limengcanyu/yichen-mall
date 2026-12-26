package com.yichen.mall.inventory.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;

/**
 * 库存周转与呆滞分析的响应体（M66）。
 *
 * <p>纯读视图：库里没有对应的表或列，全部由 {@code InventoryTurnoverService} 从
 * {@code pms_sku}（库存与成本价）与 {@code oms_order(_item)}（销量）现算。
 *
 * <p>金额口径延续 M61 的「空 ≠ 0」：{@code costPrice} 为空即未维护，该行 {@code stockAmount} 为
 * {@code null}（且 {@code stock > 0} 时计入 {@code missingCostCount}）；<b>任一行缺价则汇总
 * {@code stockAmount} 为 {@code null}</b>，绝不把缺价当 0 相加。库存为 0 的行金额恒为 0（没压钱，无需计价）。
 */
public final class InventoryTurnoverViews {

    private InventoryTurnoverViews() {
    }

    /** 区间汇总：{@code states} 五桶互斥且完备（合计 = {@code skuCount}）。 */
    public record Summary(
            @Schema(description = "统计区间天数：30 / 90 / 180", example = "90") int days,
            @Schema(description = "区间显示名", example = "近 90 天") String label,
            @Schema(description = "区间起点（含），yyyy-MM-dd", example = "2026-09-28") String from,
            @Schema(description = "区间终点（不含），yyyy-MM-dd", example = "2026-12-27") String to,
            @Schema(description = "参与统计的在售 SKU 数", example = "37") int skuCount,
            @Schema(description = "可用库存件数合计", example = "1280") long stockQty,
            @Schema(description = "锁定库存件数合计（只展示、不计价）", example = "12") long lockedQty,
            @Schema(description = "库存金额合计（任一行缺价则为 null）", example = "39680.00")
            BigDecimal stockAmount,
            @Schema(description = "缺成本价的 SKU 数（只统计 stock > 0 的行）", example = "2")
            int missingCostCount,
            @Schema(description = "期间销量件数合计（已付款，退款不回退）", example = "340") long soldQty,
            @Schema(description = "整体周转天数 = 库存件数 / 日均销量，soldQty=0 时为 null", example = "338.8")
            BigDecimal turnoverDays,
            @Schema(description = "慢销 SKU 数", example = "5") int slowCount,
            @Schema(description = "呆滞 SKU 数", example = "3") int deadCount,
            @Schema(description = "零动销 SKU 数", example = "7") int zeroCount,
            @Schema(description = "五类状态桶（顺序固定：NORMAL / SLOW / DEAD / ZERO / EMPTY）")
            List<StateBucket> states) {
    }

    /** 一个状态桶：{@code stockAmount} 同样遵守「任一行缺价则 null」。 */
    public record StateBucket(
            @Schema(description = "状态码", example = "SLOW",
                    allowableValues = {"EMPTY", "NORMAL", "SLOW", "DEAD", "ZERO"}) String state,
            @Schema(description = "状态文案", example = "慢销") String label,
            @Schema(description = "该状态 SKU 数", example = "5") int skuCount,
            @Schema(description = "该状态可用库存件数", example = "410") long stockQty,
            @Schema(description = "该状态库存金额（任一行缺价则为 null）", example = "12300.00")
            BigDecimal stockAmount) {
    }

    /** 排行一行：{@code turnoverDays} 与 {@code state} 自洽（ZERO / EMPTY 时为 null）。 */
    public record SkuRow(
            @Schema(description = "SKU ID", example = "1000") Long skuId,
            @Schema(description = "规格编码", example = "SP000100-0001") String skuNo,
            @Schema(description = "规格名", example = "曜石黑 / 128G") String skuName,
            @Schema(description = "商品名", example = "易宸旗舰手机") String spuName,
            @Schema(description = "可用库存", example = "120") int stock,
            @Schema(description = "锁定库存", example = "2") int lockedStock,
            @Schema(description = "成本价，空 = 未维护", example = "1800.00") BigDecimal costPrice,
            @Schema(description = "库存金额 = 可用库存 × 成本价；缺价为 null、库存为 0 时为 0", example = "216000.00")
            BigDecimal stockAmount,
            @Schema(description = "期间销量件数", example = "3") long soldQty,
            @Schema(description = "日均销量 = 销量 / 区间天数（4 位小数）", example = "0.0333") BigDecimal dailyAvg,
            @Schema(description = "周转天数 = 库存 / 日均销量（1 位小数），soldQty=0 时为 null", example = "3600.0")
            BigDecimal turnoverDays,
            @Schema(description = "状态码", example = "DEAD",
                    allowableValues = {"EMPTY", "NORMAL", "SLOW", "DEAD", "ZERO"}) String state,
            @Schema(description = "状态文案", example = "呆滞") String stateLabel) {
    }

    /** 排行响应：{@code state=all} 时不过滤。 */
    public record RankingView(
            @Schema(description = "统计区间天数：30 / 90 / 180", example = "90") int days,
            @Schema(description = "过滤的状态：slow / dead / zero / all（未知回落 slow）", example = "slow")
            String state,
            @Schema(description = "取前 N 条（1~50）", example = "20") int limit,
            @Schema(description = "排行行（库存金额降序 → 库存件数降序 → SKU ID 升序）") List<SkuRow> items) {
    }

    /** 逐月销量点：空月补 0，点集恒为 {@code months} 个。 */
    public record HistoryPoint(
            @Schema(description = "月份 yyyy-MM", example = "2026-12") String month,
            @Schema(description = "月份显示名", example = "12月") String label,
            @Schema(description = "该月销量件数", example = "12") long soldQty) {
    }

    /** 单 SKU 历史：SKU 不存在时名称与状态为空、点集仍补齐。 */
    public record HistoryView(
            @Schema(description = "SKU ID", example = "1000") Long skuId,
            @Schema(description = "规格编码，SKU 不存在时为 null") String skuNo,
            @Schema(description = "规格名，SKU 不存在时为 null") String skuName,
            @Schema(description = "商品名，未匹配时为 null") String spuName,
            @Schema(description = "统计月数：3 / 6 / 12", example = "6") int months,
            @Schema(description = "周转口径天数（与排行同一窗口）：30 / 90 / 180", example = "90") int days,
            @Schema(description = "当前可用库存，SKU 不存在时为 0", example = "120") int stock,
            @Schema(description = "当前周转天数，无销量或 SKU 不存在时为 null", example = "3600.0")
            BigDecimal turnoverDays,
            @Schema(description = "当前状态码，SKU 不存在时为 null") String state,
            @Schema(description = "当前状态文案，SKU 不存在时为 null") String stateLabel,
            @Schema(description = "按月升序的销量点，恒为 months 个") List<HistoryPoint> points) {
    }
}
