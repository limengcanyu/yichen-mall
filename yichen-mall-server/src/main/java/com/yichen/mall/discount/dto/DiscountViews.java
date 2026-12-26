package com.yichen.mall.discount.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;

/**
 * 价格与让利复盘的响应体（M68）。
 *
 * <p>纯读视图：库里没有对应的表或列，全部由 {@code DiscountService} 从 {@code oms_order}
 * （四层金额）、{@code oms_order_item}（原价快照）、{@code mkt_coupon}（券名）现算。
 *
 * <p>口径延续 M61 的「空 ≠ 0」：分母为 0 时比率一律 {@code null}（「算不出」），不写 {@code 0.00}；
 * 确实为 0 的金额写 {@code 0.00}。
 */
public final class DiscountViews {

    private DiscountViews() {
    }

    /**
     * 让利概览：{@code discountAmount = flashAmount + promotionAmount + couponAmount + pointAmount}，
     * {@code goodsAmount − promotionAmount − couponAmount − pointAmount + freightAmount = payAmount}
     * （限时折扣已含在 {@code goodsAmount} 内，<b>不再减一次</b>）。
     */
    public record Summary(
            @Schema(description = "统计窗口天数：7 / 30 / 90", example = "30") int days,
            @Schema(description = "窗口显示名", example = "近 30 天") String label,
            @Schema(description = "窗口起点（含），yyyy-MM-dd HH:mm", example = "2026-11-26 18:30")
            String start,
            @Schema(description = "窗口终点（不含），yyyy-MM-dd HH:mm", example = "2026-12-26 18:30")
            String end,
            @Schema(description = "有效订单数（实付 − 已退 > 0，全退单不计）", example = "42") long orderCount,
            @Schema(description = "原价商品额：Σ 明细原价 × 件数", example = "32800.00")
            BigDecimal originalAmount,
            @Schema(description = "成交商品额：Σ 订单商品额（已含限时折扣，不含运费）", example = "30100.00")
            BigDecimal goodsAmount,
            @Schema(description = "限时折扣让利（明细级：Σ max(原价 − 成交价, 0) × 件数）", example = "2700.00")
            BigDecimal flashAmount,
            @Schema(description = "满减让利", example = "1600.00") BigDecimal promotionAmount,
            @Schema(description = "优惠券让利", example = "900.00") BigDecimal couponAmount,
            @Schema(description = "积分抵扣金额", example = "260.00") BigDecimal pointAmount,
            @Schema(description = "让利合计（四层之和）", example = "5460.00") BigDecimal discountAmount,
            @Schema(description = "让利率（%，2 位）：让利合计 / 原价商品额；原价额为 0 时为 null", example = "16.65")
            BigDecimal discountRate,
            @Schema(description = "运费合计", example = "0.00") BigDecimal freightAmount,
            @Schema(description = "实付合计（含运费）", example = "27340.00") BigDecimal payAmount,
            @Schema(description = "净实付（实付 − 已退款合计）", example = "26890.00") BigDecimal netPayAmount,
            @Schema(description = "客单价（净实付 / 单数，含运费）", example = "640.24") BigDecimal aov,
            @Schema(description = "有让利单数（四层至少一层 > 0）", example = "31") long discountOrderCount,
            @Schema(description = "有让利单占比（%）", example = "73.81") BigDecimal discountOrderRate,
            @Schema(description = "无让利单数（比较基准的单数）", example = "11") long baseOrderCount,
            @Schema(description = "无让利单客单价（比较基准）；无此类单时为 null", example = "480.00")
            BigDecimal baseAov,
            @Schema(description = "有让利单商品客单价（Σ 商品额 / 有让利单数）；无此类单时为 null", example = "716.67")
            BigDecimal goodsAov,
            @Schema(description = "有让利单相对无让利单的客单提升（%）；基准为 null 或 0 时为 null", example = "49.31")
            BigDecimal liftRate) {
    }

    /** 按天趋势：点集恒为 {@code days} 个（无成交的日子补 0，让利率为 null）。 */
    public record Trend(
            @Schema(description = "统计窗口天数：7 / 30 / 90", example = "30") int days,
            @Schema(description = "逐日点集，按日期升序、恒 days 个") List<Point> points) {
    }

    /** 一天：{@code discountAmount} 为该日四层让利合计。 */
    public record Point(
            @Schema(description = "日期 yyyy-MM-dd", example = "2026-12-26") String date,
            @Schema(description = "显示名 MM-dd", example = "12-26") String label,
            @Schema(description = "当日有效订单数", example = "3") long orderCount,
            @Schema(description = "当日原价商品额", example = "2400.00") BigDecimal originalAmount,
            @Schema(description = "当日让利合计", example = "380.00") BigDecimal discountAmount,
            @Schema(description = "当日让利率（%）；原价额为 0 时为 null", example = "15.83")
            BigDecimal discountRate) {
    }

    /**
     * 来源排行：{@code type} 取 promotion / coupon / flash / point 之一。
     *
     * <p>{@code totalAmount} 是<b>该类</b>在窗口内的让利合计（不是全站让利），所以 {@code share}
     * 的分子分母同类；被 {@code limit} 截断时 Σshare &lt; 100 属正常。
     */
    public record Sources(
            @Schema(description = "让利来源类型", example = "promotion",
                    allowableValues = {"promotion", "coupon", "flash", "point"}) String type,
            @Schema(description = "返回条数上限 1~20", example = "10") int limit,
            @Schema(description = "该类在窗口内的让利合计", example = "1600.00") BigDecimal totalAmount,
            @Schema(description = "排行行，按让利额降序") List<Item> items) {
    }

    /** 一条来源：{@code goodsAov} 为该来源覆盖单的商品客单价，{@code liftRate} 相对无让利单基准。 */
    public record Item(
            @Schema(description = "来源 id（活动 id / 券模板 id）；为空时为 null", example = "1") Long id,
            @Schema(description = "来源名称（满减与折扣取订单快照、券取模板现值、积分为固定文案）",
                    example = "演示满减") String name,
            @Schema(description = "覆盖订单数", example = "18") long orderCount,
            @Schema(description = "让利金额", example = "1440.00") BigDecimal discountAmount,
            @Schema(description = "占该类让利合计的比（%）", example = "90.00") BigDecimal share,
            @Schema(description = "覆盖单的商品客单价（Σ 商品额 / 单数）", example = "820.00")
            BigDecimal goodsAov,
            @Schema(description = "商品客单价相对无让利单基准的提升（%）；算不出时为 null", example = "70.83")
            BigDecimal liftRate) {
    }

    /** 叠加层数分布：固定 5 桶（0~4 层），{@code Σ orderCount = 总单数}。 */
    public record Stacking(
            @Schema(description = "有效订单总数", example = "42") long orderCount,
            @Schema(description = "0~4 层分布，顺序固定") List<Bucket> buckets) {
    }

    /** 一个桶：{@code rate} 为单数占比（%）。 */
    public record Bucket(
            @Schema(description = "让利层数 0~4", example = "1") int layers,
            @Schema(description = "层数显示名", example = "1 层") String label,
            @Schema(description = "该层的订单数", example = "21") long orderCount,
            @Schema(description = "该层占全部有效单的比例（%）", example = "50.00") BigDecimal rate,
            @Schema(description = "该层让利合计", example = "2100.00") BigDecimal discountAmount) {
    }
}
