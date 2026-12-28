package com.yichen.mall.discount.dto;

import java.math.BigDecimal;

/**
 * 价格与让利复盘的只读行模型（M68）：{@code @Select} 位置映射的载体，不对外暴露。
 *
 * <p>record 走位置映射，<b>SQL 的列顺序必须与构造器一致</b>（同 M63 / M66 / M67）。
 * 单据级聚合的金额 {@code SUM} 在空窗口返回 {@code null}，{@code DiscountService} 统一按
 * {@code amount2} 兜底成 {@code 0.00}；{@code COUNT} 恒非空。
 *
 * <p><b>基本类型字段不能留 {@code null}</b>：{@code promotionOrders / couponOrders / pointOrders}
 * 三个 {@code long} 由 {@code SUM(CASE ...)} 得来，空集同样是 {@code null}，SQL 里必须
 * {@code COALESCE(..., 0)}（M68 首版漏了，干净卷上空窗口直接 500）。
 * 新增 record 时，凡基本类型字段都要确认聚合在空集下非 {@code null}，或改包装类型。
 */
public final class DiscountRows {

    private DiscountRows() {
    }

    /**
     * 单据级区间聚合。
     *
     * <p>{@code promotionOrders / couponOrders / pointOrders / pointGoodsAmount} 用
     * {@code SUM(CASE WHEN ... THEN 1 ELSE 0 END)} 一条 SQL 带出来，避免为「积分排行」再查一遍。
     */
    public record OrderAgg(long orderCount, BigDecimal goodsAmount, BigDecimal promotionAmount,
                           BigDecimal couponAmount, BigDecimal pointAmount, BigDecimal freightAmount,
                           BigDecimal payAmount, BigDecimal netPayAmount, long promotionOrders,
                           long couponOrders, long pointOrders, BigDecimal pointGoodsAmount) {

        /** 空窗口兜底：COUNT 为 0、所有金额 null（service 侧再走 amount2）。 */
        public static OrderAgg empty() {
            return new OrderAgg(0, null, null, null, null, null, null, null, 0, 0, 0, null);
        }
    }

    /** 明细级区间聚合：原价商品额与限时折扣让利（{@code origin_price > sku_price} 才算折扣）。 */
    public record LineAgg(BigDecimal originalAmount, BigDecimal flashAmount) {

        public static LineAgg empty() {
            return new LineAgg(null, null);
        }
    }

    /** 无让利单基准：四层（含明细级限时折扣）全为 0 的单数与其商品额。 */
    public record BaseAgg(long orderCount, BigDecimal goodsAmount) {

        public static BaseAgg empty() {
            return new BaseAgg(0, null);
        }
    }

    /** 按天单据聚合（{@code LEFT(pay_time, 10)} 分桶）。 */
    public record DayOrder(String day, long orderCount, BigDecimal goodsAmount, BigDecimal promotionAmount,
                           BigDecimal couponAmount, BigDecimal pointAmount, BigDecimal payAmount,
                           BigDecimal netPayAmount) {
    }

    /** 按天明细聚合。 */
    public record DayLine(String day, BigDecimal originalAmount, BigDecimal flashAmount) {
    }

    /**
     * 来源排行行。
     *
     * <p>{@code id} 可能为 {@code null}（券被物理删除后的历史单、明细没记活动 id 的折扣），
     * 名称由 service 回落成「优惠券#id」/「限时折扣」。
     */
    public record SourceRow(Long id, String name, long orderCount, BigDecimal amount, BigDecimal goodsAmount) {
    }

    /** 叠加层数桶：{@code layers} 为该单非零让利层数（0~4）。 */
    public record LayerRow(int layers, long orderCount, BigDecimal amount) {
    }
}
