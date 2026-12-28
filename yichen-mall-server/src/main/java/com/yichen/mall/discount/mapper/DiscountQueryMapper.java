package com.yichen.mall.discount.mapper;

import com.yichen.mall.discount.dto.DiscountRows;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 价格与让利复盘的只读查询（M68）。
 *
 * <p><b>零 UPDATE、零 DDL</b>：所有数字从 {@code oms_order}（四层金额与支付时间）、
 * {@code oms_order_item}（{@code origin_price} 原价快照）、{@code mkt_coupon}（券名现值）现算，
 * 不落复盘表、不加索引（走 M26 建的 {@code idx_pay_time}）。
 *
 * <p>租户条件一律由 {@code TenantLineInnerInterceptor} 追加（M43 R1），<b>这里不写 tenant 条件</b>
 * ——它同时改写 JOIN 的两张表与派生表/子查询里的每一张物理表。
 *
 * <p>两条口径在这层落地，改必须连第 44 套 e2e 一起改：
 * <ol>
 *   <li><b>有效单</b>：{@code pay_time IS NOT NULL AND (pay_amount − COALESCE(refunded_amount,0)) > 0}
 *       ——全退单不计（钱退回去了、没换来成交），部分退款按原单金额计。</li>
 *   <li><b>限时折扣只在明细级</b>：{@code total_amount} 已是折后成交额，
 *       单据级四层里<b>不含</b> {@code flashAmount}，别再减一次。</li>
 * </ol>
 */
public interface DiscountQueryMapper {

    /**
     * 单据级区间聚合（summary / sources / trend 共用一次）。
     *
     * <p>空窗口时 {@code COUNT} 为 0、金额列 {@code SUM} 为 {@code null}（service 侧 amount2 兜底），
     * 而映射到基本类型 {@code long} 的三个 {@code SUM(CASE ...)} 必须自带
     * {@code COALESCE(..., 0)}——空集时它们同样是 {@code null}，MyBatis 往 {@code long} 参数塞
     * {@code null} 会直接抛 {@code ReflectionException} 让接口 500（M68 首版漏了这三处，
     * 干净卷上「近 7 天无已付款订单」就整页 500，第 44 套 e2e 首条断言即红）。
     */
    @Select("SELECT COUNT(*), SUM(total_amount), SUM(promotion_amount), SUM(coupon_amount), "
            + "SUM(points_amount), SUM(freight_amount), SUM(pay_amount), "
            + "SUM(pay_amount - COALESCE(refunded_amount, 0)), "
            + "COALESCE(SUM(CASE WHEN promotion_amount > 0 THEN 1 ELSE 0 END), 0), "
            + "COALESCE(SUM(CASE WHEN coupon_amount > 0 THEN 1 ELSE 0 END), 0), "
            + "COALESCE(SUM(CASE WHEN points_amount > 0 THEN 1 ELSE 0 END), 0), "
            + "SUM(CASE WHEN points_amount > 0 THEN total_amount ELSE 0 END) "
            + "FROM oms_order "
            + "WHERE deleted = 0 AND pay_time IS NOT NULL "
            + "AND pay_time >= #{start} AND pay_time < #{end} "
            + "AND (pay_amount - COALESCE(refunded_amount, 0)) > 0")
    DiscountRows.OrderAgg orderAggBetween(@Param("start") LocalDateTime start,
                                          @Param("end") LocalDateTime end);

    /**
     * 明细级区间聚合：原价商品额与限时折扣让利。
     *
     * <p>{@code GREATEST(origin_price − sku_price, 0)} 让「没打折时两者相等」的行自然贡献 0，
     * 不需要判断 {@code flash_sale_id} 是否为空（历史脏数据也不会算成负数让利）。
     */
    @Select("SELECT SUM(i.origin_price * i.quantity), "
            + "SUM(GREATEST(i.origin_price - i.sku_price, 0) * i.quantity) "
            + "FROM oms_order_item i "
            + "JOIN oms_order o ON o.id = i.order_id "
            + "WHERE i.deleted = 0 AND o.deleted = 0 AND o.pay_time IS NOT NULL "
            + "AND o.pay_time >= #{start} AND o.pay_time < #{end} "
            + "AND (o.pay_amount - COALESCE(o.refunded_amount, 0)) > 0")
    DiscountRows.LineAgg lineAggBetween(@Param("start") LocalDateTime start,
                                        @Param("end") LocalDateTime end);

    /**
     * 无让利单基准：单据三层全 0 <b>且</b> 明细没有折扣的单。
     *
     * <p>只用单据三层判断会把「只打了限时折扣」的单错算进基准，所以带 {@code NOT EXISTS} 明细条件
     * （M43 实测租户插件会改写子查询里的表，无需手写 tenant）。
     */
    @Select("SELECT COUNT(*), SUM(o.total_amount) "
            + "FROM oms_order o "
            + "WHERE o.deleted = 0 AND o.pay_time IS NOT NULL "
            + "AND o.pay_time >= #{start} AND o.pay_time < #{end} "
            + "AND (o.pay_amount - COALESCE(o.refunded_amount, 0)) > 0 "
            + "AND o.promotion_amount = 0 AND o.coupon_amount = 0 AND o.points_amount = 0 "
            + "AND NOT EXISTS (SELECT 1 FROM oms_order_item i "
            + "WHERE i.order_id = o.id AND i.deleted = 0 AND i.origin_price > i.sku_price)")
    DiscountRows.BaseAgg baseAggBetween(@Param("start") LocalDateTime start,
                                        @Param("end") LocalDateTime end);

    /** 按天单据聚合：{@code LEFT(pay_time, 10)} 分桶（{@code DATE_FORMAT} 会被租户插件判 500，M63 踩坑）。 */
    @Select("SELECT LEFT(pay_time, 10), COUNT(*), SUM(total_amount), SUM(promotion_amount), "
            + "SUM(coupon_amount), SUM(points_amount), SUM(pay_amount), "
            + "SUM(pay_amount - COALESCE(refunded_amount, 0)) "
            + "FROM oms_order "
            + "WHERE deleted = 0 AND pay_time IS NOT NULL "
            + "AND pay_time >= #{start} AND pay_time < #{end} "
            + "AND (pay_amount - COALESCE(refunded_amount, 0)) > 0 "
            + "GROUP BY LEFT(pay_time, 10)")
    List<DiscountRows.DayOrder> dailyOrderBetween(@Param("start") LocalDateTime start,
                                                  @Param("end") LocalDateTime end);

    /** 按天明细聚合。 */
    @Select("SELECT LEFT(o.pay_time, 10), SUM(i.origin_price * i.quantity), "
            + "SUM(GREATEST(i.origin_price - i.sku_price, 0) * i.quantity) "
            + "FROM oms_order_item i "
            + "JOIN oms_order o ON o.id = i.order_id "
            + "WHERE i.deleted = 0 AND o.deleted = 0 AND o.pay_time IS NOT NULL "
            + "AND o.pay_time >= #{start} AND o.pay_time < #{end} "
            + "AND (o.pay_amount - COALESCE(o.refunded_amount, 0)) > 0 "
            + "GROUP BY LEFT(o.pay_time, 10)")
    List<DiscountRows.DayLine> dailyLineBetween(@Param("start") LocalDateTime start,
                                                @Param("end") LocalDateTime end);

    /**
     * 满减排行：按活动 id 分组，名称取该活动下单快照的名字。
     *
     * <p>同一活动改过名时历史单带着旧名，这里用 {@code MAX(promotion_name)} 取其一（不会因为改名
     * 把同一活动拆成两行）；真正的历史名保留在订单行上，排行只做展示。
     */
    @Select("SELECT o.promotion_id, MAX(o.promotion_name), COUNT(*), SUM(o.promotion_amount), "
            + "SUM(o.total_amount) "
            + "FROM oms_order o "
            + "WHERE o.deleted = 0 AND o.pay_time IS NOT NULL "
            + "AND o.pay_time >= #{start} AND o.pay_time < #{end} "
            + "AND (o.pay_amount - COALESCE(o.refunded_amount, 0)) > 0 "
            + "AND o.promotion_amount > 0 "
            + "GROUP BY o.promotion_id "
            + "ORDER BY SUM(o.promotion_amount) DESC, COUNT(*) DESC, o.promotion_id ASC "
            + "LIMIT #{limit}")
    List<DiscountRows.SourceRow> sourcePromotions(@Param("start") LocalDateTime start,
                                                  @Param("end") LocalDateTime end,
                                                  @Param("limit") int limit);

    /**
     * 券排行：按券模板 id 分组，名称取 {@code mkt_coupon.name} <b>现值</b>。
     *
     * <p>订单只存 {@code coupon_id}、没有券名快照（M22 的历史限制），所以券改名后排行会显示新名字
     * ——页面口径句里写明。模板被删时 {@code name} 为 {@code null}，service 回落「优惠券#id」。
     */
    @Select("SELECT o.coupon_id, MAX(c.name), COUNT(*), SUM(o.coupon_amount), SUM(o.total_amount) "
            + "FROM oms_order o "
            + "LEFT JOIN mkt_coupon c ON c.id = o.coupon_id AND c.deleted = 0 "
            + "WHERE o.deleted = 0 AND o.pay_time IS NOT NULL "
            + "AND o.pay_time >= #{start} AND o.pay_time < #{end} "
            + "AND (o.pay_amount - COALESCE(o.refunded_amount, 0)) > 0 "
            + "AND o.coupon_amount > 0 "
            + "GROUP BY o.coupon_id "
            + "ORDER BY SUM(o.coupon_amount) DESC, COUNT(*) DESC, o.coupon_id ASC "
            + "LIMIT #{limit}")
    List<DiscountRows.SourceRow> sourceCoupons(@Param("start") LocalDateTime start,
                                               @Param("end") LocalDateTime end,
                                               @Param("limit") int limit);

    /**
     * 限时折扣排行：先按「单 × 活动」压到一行（否则一单多行会重复计单据金额），再按活动汇总。
     *
     * <p>已知近似：一单命中两个不同折扣活动时，该单的 {@code total_amount} 会在两行各计一次，
     * 两行的商品客单价都略偏高（真实场景极少，且只影响展示用的对比基准）。
     */
    @Select("SELECT t.flash_id, MAX(t.flash_name), COUNT(*), SUM(t.amount), SUM(t.goods) "
            + "FROM (SELECT o.id AS order_id, i.flash_sale_id AS flash_id, "
            + "MAX(i.flash_sale_name) AS flash_name, "
            + "SUM(GREATEST(i.origin_price - i.sku_price, 0) * i.quantity) AS amount, "
            + "MAX(o.total_amount) AS goods "
            + "FROM oms_order_item i "
            + "JOIN oms_order o ON o.id = i.order_id "
            + "WHERE i.deleted = 0 AND o.deleted = 0 AND o.pay_time IS NOT NULL "
            + "AND o.pay_time >= #{start} AND o.pay_time < #{end} "
            + "AND (o.pay_amount - COALESCE(o.refunded_amount, 0)) > 0 "
            + "AND i.origin_price > i.sku_price "
            + "GROUP BY o.id, i.flash_sale_id) t "
            + "GROUP BY t.flash_id "
            + "ORDER BY SUM(t.amount) DESC, COUNT(*) DESC, t.flash_id ASC "
            + "LIMIT #{limit}")
    List<DiscountRows.SourceRow> sourceFlash(@Param("start") LocalDateTime start,
                                             @Param("end") LocalDateTime end,
                                             @Param("limit") int limit);

    /**
     * 叠加层数分布：0~4 层各有多少单、让了多少。
     *
     * <p>限时折扣是明细级，所以 LEFT JOIN 一个「本窗口内每单的折扣额」派生表把它提到单据级；
     * 派生表自己带窗口与有效单条件（否则会物化全表明细，十万单级别会明显变慢）。
     * 派生表包一层是为了能用 {@code GROUP BY t.layers} 的分组，避免重复书写整段 CASE（易错）。
     */
    @Select("SELECT t.layers, COUNT(*), SUM(t.amount) "
            + "FROM (SELECT "
            + "(CASE WHEN o.promotion_amount > 0 THEN 1 ELSE 0 END "
            + "+ CASE WHEN o.coupon_amount > 0 THEN 1 ELSE 0 END "
            + "+ CASE WHEN o.points_amount > 0 THEN 1 ELSE 0 END "
            + "+ CASE WHEN COALESCE(f.flash, 0) > 0 THEN 1 ELSE 0 END) AS layers, "
            + "(o.promotion_amount + o.coupon_amount + o.points_amount "
            + "+ COALESCE(f.flash, 0)) AS amount "
            + "FROM oms_order o "
            + "LEFT JOIN (SELECT i.order_id AS order_id, "
            + "SUM(GREATEST(i.origin_price - i.sku_price, 0) * i.quantity) AS flash "
            + "FROM oms_order_item i "
            + "JOIN oms_order o2 ON o2.id = i.order_id "
            + "WHERE i.deleted = 0 AND o2.deleted = 0 AND o2.pay_time IS NOT NULL "
            + "AND o2.pay_time >= #{start} AND o2.pay_time < #{end} "
            + "AND (o2.pay_amount - COALESCE(o2.refunded_amount, 0)) > 0 "
            + "GROUP BY i.order_id) f ON f.order_id = o.id "
            + "WHERE o.deleted = 0 AND o.pay_time IS NOT NULL "
            + "AND o.pay_time >= #{start} AND o.pay_time < #{end} "
            + "AND (o.pay_amount - COALESCE(o.refunded_amount, 0)) > 0) t "
            + "GROUP BY t.layers")
    List<DiscountRows.LayerRow> layerAggBetween(@Param("start") LocalDateTime start,
                                               @Param("end") LocalDateTime end);
}
