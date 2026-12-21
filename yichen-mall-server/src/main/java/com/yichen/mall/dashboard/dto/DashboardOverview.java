package com.yichen.mall.dashboard.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 管理端运营看板（工作台二期）响应。
 *
 * <p>字段口径见 {@code docs/设计_M26-运营看板.md} §3：区间一律左闭右开，金额两位小数，
 * 比率与环比均以「百分数」表达（如 12.5 表示 12.5%），环比上期为 0 时返回 {@code null}（前端显示「—」）。
 */
@Schema(description = "运营看板概览：区间 KPI、环比、趋势、待办、热销与低库存")
public record DashboardOverview(
        @Schema(description = "统计区间") Range range,
        @Schema(description = "本期指标") Metrics metrics,
        @Schema(description = "上一等长区间指标，用于对照") Metrics prev,
        @Schema(description = "按天趋势，长度等于区间天数") List<TrendPoint> trend,
        @Schema(description = "热销 Top 5（按已付款件数）") List<HotProduct> hotProducts,
        @Schema(description = "低库存 SKU Top 10（按可售升序）") List<LowStockSku> lowStock,
        @Schema(description = "全量待办计数（不随区间变化）") Todos todos,
        @Schema(description = "保留一期：累计订单数", example = "128") long orderTotal,
        @Schema(description = "保留一期：订单状态分布，键为状态值") Map<String, Long> statusCounts,
        @Schema(description = "保留一期：累计交易额（已支付/已发货/已完成）", example = "12345.60")
        BigDecimal salesAmount) {

    /** 统计区间：days 为 1/7/30，日期均为 yyyy-MM-dd。 */
    @Schema(description = "统计区间")
    public record Range(
            @Schema(description = "区间天数", allowableValues = {"1", "7", "30"}, example = "7") int days,
            @Schema(description = "区间显示名", example = "近 7 天") String label,
            @Schema(description = "区间起始日（含）", example = "2026-12-15") String startDate,
            @Schema(description = "区间结束日（含）", example = "2026-12-21") String endDate) {
    }

    /** 一组区间指标；本期与上期结构相同。 */
    @Schema(description = "区间指标")
    public record Metrics(
            @Schema(description = "GMV：区间内支付时间落在区间的订单实付合计（含之后退款的单）",
                    example = "12345.60")
            BigDecimal gmv,
            @Schema(description = "净 GMV：GMV 减区间内已退款金额，下限 0", example = "11890.10")
            BigDecimal netGmv,
            @Schema(description = "下单数：区间内创建的订单数", example = "96") long orders,
            @Schema(description = "付款单数：区间内完成支付的订单数", example = "78") long paidOrders,
            @Schema(description = "客单价：GMV / 付款单数，付款单为 0 时 0", example = "158.28")
            BigDecimal aov,
            @Schema(description = "支付转化率（%）：付款单数 / 下单数", example = "81.3") BigDecimal payRate,
            @Schema(description = "退款金额：区间内退款到账的合计", example = "455.50")
            BigDecimal refundAmount,
            @Schema(description = "退款率（%）：退款金额 / GMV", example = "3.7") BigDecimal refundRate,
            @Schema(description = "新增会员数", example = "6") long newMembers,
            @Schema(description = "新增收藏数", example = "12") long favorites,
            @Schema(description = "浏览人数（去重）", example = "43") long viewUsers,
            @Schema(description = "与上一等长区间对比，上期为 0 时各项为 null") Compare compare) {
    }

    /** 环比：百分数差值，正为增长、负为下降；上期为 0 时返回 null。 */
    @Schema(description = "环比（%）")
    public record Compare(
            @Schema(description = "GMV 环比", example = "12.5") BigDecimal gmv,
            @Schema(description = "净 GMV 环比", example = "10.0") BigDecimal netGmv,
            @Schema(description = "付款单数环比", example = "-4.2") BigDecimal paidOrders,
            @Schema(description = "客单价环比", example = "17.4") BigDecimal aov) {
    }

    /** 某一天的付款单数与 GMV。 */
    @Schema(description = "趋势点")
    public record TrendPoint(
            @Schema(description = "日期", example = "2026-12-21") String date,
            @Schema(description = "当日付款单数", example = "12") long orders,
            @Schema(description = "当日 GMV", example = "1980.00") BigDecimal gmv) {
    }

    /** 热销商品：按已付款件数。 */
    @Schema(description = "热销商品")
    public record HotProduct(
            @Schema(description = "SPU ID", example = "100") long spuId,
            @Schema(description = "商品名（商品被删时为「商品已删除」）", example = "易宸手冲咖啡壶") String spuName,
            @Schema(description = "已付款件数", example = "23") long quantity,
            @Schema(description = "已付款金额", example = "2068.00") BigDecimal amount) {
    }

    /** 低库存 SKU。 */
    @Schema(description = "低库存 SKU")
    public record LowStockSku(
            @Schema(description = "SKU ID", example = "1") long skuId,
            @Schema(description = "SKU 名", example = "米白 / 500ml") String skuName,
            @Schema(description = "所属商品名", example = "易宸手冲咖啡壶") String spuName,
            @Schema(description = "可售库存 = stock - locked_stock", example = "3") int available,
            @Schema(description = "锁定库存", example = "2") int locked) {
    }

    /** 待办：都是当前累计值，不受区间影响。 */
    @Schema(description = "待办计数")
    public record Todos(
            @Schema(description = "待发货订单数", example = "5") long pendingShip,
            @Schema(description = "待审核退款数", example = "2") long pendingRefund,
            @Schema(description = "待商家补发（换货）数", example = "1") long pendingReship,
            @Schema(description = "待买家补差价数", example = "0") long pendingDiffPay,
            @Schema(description = "待回复评价数（显示中且回复为空）", example = "6") long pendingReplyComments,
            @Schema(description = "低库存 SKU 总数（不限前 10）", example = "4") long lowStockCount) {
    }
}
