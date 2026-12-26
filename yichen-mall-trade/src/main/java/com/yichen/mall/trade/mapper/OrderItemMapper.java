package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.dto.InventoryTurnoverRows;
import com.yichen.mall.trade.entity.OrderItem;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 订单明细 Mapper。
 */
public interface OrderItemMapper extends BaseMapper<OrderItem> {

    /**
     * 区间热销：已付款订单（支付时间落区间）的明细按 SPU 聚合件数与金额。
     *
     * <p>排序按件数、金额、SPU ID 三级兜底，同量时翻页/多次调用顺序稳定；
     * 商品被删时用 {@code LEFT JOIN} 保留聚合结果并回落「商品已删除」。
     */
    @Select("SELECT i.spu_id AS spu_id, COALESCE(s.name, '商品已删除') AS spu_name, "
            + "SUM(i.quantity) AS qty, COALESCE(SUM(i.total_amount), 0) AS amount "
            + "FROM oms_order_item i "
            + "JOIN oms_order o ON o.id = i.order_id AND o.deleted = 0 "
            + "  AND o.pay_time >= #{start} AND o.pay_time < #{end} "
            + "LEFT JOIN pms_spu s ON s.id = i.spu_id "
            + "WHERE i.deleted = 0 "
            + "GROUP BY i.spu_id, s.name "
            + "ORDER BY qty DESC, amount DESC, i.spu_id DESC LIMIT #{limit}")

    List<Map<String, Object>> selectHotProducts(@Param("start") LocalDateTime start,
                                                @Param("end") LocalDateTime end,
                                                @Param("limit") int limit);

    /**
     * 导出订单明细（M53）：一行一条明细，按订单 {@code created_at} 过滤（左闭右开）。
     *
     * <p>SQL 里**不写 tenant 条件**——租户插件会改写语句里的每一张表（含派生表），手写会双份。
     * {@code pms_sku} / {@code pms_spu} 不带 {@code deleted = 0}：商品被逻辑删后编码仍要能读出来，
     * 行不存在时该两列为 NULL，导出层按空串输出。退款件数用派生表一次聚合，避免 5000 行跑 5000 次子查询。
     *
     * <p>**列顺序必须与 {@link OrderItemExportRow} 的字段顺序逐列对应**：MyBatis 映射 record 走位置
     * 自动映射（不按别名），错位会把 {@code sku_id} 塞进 {@code spuName} 报「Cannot determine value type」。
     */
    @Select("<script>"
            + "SELECT o.order_no AS orderNo, o.status AS status, o.user_id AS userId, "
            + "o.created_at AS createdAt, o.pay_time AS payTime, "
            + "s.sku_no AS skuNo, i.spu_id AS spuId, p.name AS spuName, "
            + "i.sku_id AS skuId, i.sku_name AS skuName, i.quantity AS quantity, "
            + "i.sku_price AS skuPrice, i.origin_price AS originPrice, "
            + "i.flash_sale_name AS flashSaleName, i.total_amount AS lineAmount, "
            + "COALESCE(r.qty, 0) AS refundedQuantity, "
            + "o.pay_amount AS orderPayAmount, o.refunded_amount AS orderRefundedAmount "
            + "FROM oms_order_item i "
            + "JOIN oms_order o ON o.id = i.order_id AND o.deleted = 0 "
            + "LEFT JOIN pms_sku s ON s.id = i.sku_id "
            + "LEFT JOIN pms_spu p ON p.id = i.spu_id "
            + "LEFT JOIN (SELECT ri.order_item_id AS item_id, SUM(ri.quantity) AS qty "
            + "FROM oms_refund_item ri "
            + "JOIN oms_refund rf ON rf.id = ri.refund_id AND rf.deleted = 0 AND rf.status = 1 "
            + "WHERE ri.deleted = 0 GROUP BY ri.order_item_id) r ON r.item_id = i.id "
            + "WHERE i.deleted = 0 "
            + "<if test='status != null'> AND o.status = #{status}</if>"
            + "<if test='orderNo != null'> AND o.order_no LIKE CONCAT('%', #{orderNo}, '%')</if>"
            + "<if test='start != null'> AND o.created_at &gt;= #{start}</if>"
            + "<if test='end != null'> AND o.created_at &lt; #{end}</if>"
            + "ORDER BY o.id ASC, i.id ASC LIMIT #{limit}"
            + "</script>")
    List<OrderItemExportRow> exportItems(@Param("status") Integer status,
                                         @Param("orderNo") String orderNo,
                                         @Param("start") LocalDateTime start,
                                         @Param("end") LocalDateTime end,
                                         @Param("limit") int limit);

    /**
     * 区间销量按 SKU 聚合（M66 库存周转）：支付时间落在 {@code [start, end)} 的订单明细求和。
     *
     * <p>先按 {@code oms_order.idx_pay_time} 圈订单、再用 {@code oms_order_item.idx_order} 关联明细，
     * 因此不建任何新索引（见 {@code docs/设计_M66-库存周转与呆滞分析.md} 第四节）。
     *
     * <p>**退款、取消、超时都不回退**——与 {@code pms_spu.sold_count} 同口径，故不可与 M26 看板
     * 含退款的 GMV 互相校验。无销量的 SKU 不出行，调用方按 0 补齐。
     */
    @Select("SELECT i.sku_id AS sku_id, SUM(i.quantity) AS sold_qty FROM oms_order_item i "
            + "JOIN oms_order o ON o.id = i.order_id AND o.deleted = 0 "
            + "  AND o.pay_time >= #{start} AND o.pay_time < #{end} "
            + "WHERE i.deleted = 0 GROUP BY i.sku_id")
    List<InventoryTurnoverRows.SkuSold> soldQtyBySku(@Param("start") LocalDateTime start,
                                                     @Param("end") LocalDateTime end);

    /**
     * 单 SKU 按月销量（M66 单 SKU 抽屉）：口径同 {@link #soldQtyBySku}，按月分组。
     *
     * <p>空月不出行，由调用方按 0 补齐。
     */
    @Select("SELECT DATE_FORMAT(o.pay_time, '%Y-%m') AS month, SUM(i.quantity) AS sold_qty "
            + "FROM oms_order_item i "
            + "JOIN oms_order o ON o.id = i.order_id AND o.deleted = 0 "
            + "  AND o.pay_time >= #{start} AND o.pay_time < #{end} "
            + "WHERE i.deleted = 0 AND i.sku_id = #{skuId} "
            + "GROUP BY DATE_FORMAT(o.pay_time, '%Y-%m')")
    List<InventoryTurnoverRows.MonthSold> soldQtyByMonth(@Param("skuId") Long skuId,
                                                         @Param("start") LocalDateTime start,
                                                         @Param("end") LocalDateTime end);
}
