package com.yichen.mall.replenish.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 补货建议的跨域只读查询（M55）。
 *
 * <p>建议量要同时看 SKU 库存（product）与已付款销量（trade），跨模块聚合在本仓只有 server 这一层能做，
 * 所以集中到这一个 mapper：<b>只 SELECT，不写任何表</b>。租户条件由 {@code TenantLineInnerInterceptor}
 * 自动追加到语句里的每一张表，这里不写 tenant 条件。
 */
@Mapper
public interface ReplenishQueryMapper {

    /**
     * SKU 行（含商品名与业务编码）。{@code skuIds} 为空时返回全部在售 SKU。
     *
     * <p>列顺序与 {@link ReplenishSkuRow} 字段顺序逐列一致（位置映射，见该 record 注释）。
     */
    @Select("""
            <script>
            SELECT s.id AS sku_id, s.spu_id, s.sku_no,
                   s.name AS sku_name, p.name AS spu_name,
                   s.stock, s.locked_stock, s.status, s.supplier_id, s.cost_price
            FROM pms_sku s
            JOIN pms_spu p ON p.id = s.spu_id
            WHERE s.deleted = 0 AND p.deleted = 0 AND s.status = 1
            <if test="keyword != null and keyword != ''">
                AND (s.sku_no LIKE CONCAT('%', #{keyword}, '%')
                     OR s.name LIKE CONCAT('%', #{keyword}, '%')
                     OR p.name LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="skuIds != null and skuIds.size() > 0">
                AND s.id IN
                <foreach collection="skuIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </if>
            ORDER BY s.id
            </script>
            """)
    List<ReplenishSkuRow> selectSkuRows(@Param("keyword") String keyword,
                                        @Param("skuIds") List<Long> skuIds);

    /**
     * 窗口内每个 SKU 的已付款件数。判定只看 {@code oms_order.pay_time} 是否落在窗口内
     * （与 {@code pms_spu.sold_count} 的「已付款件数」同口径：付过就算卖过，取消/超时不回退）。
     */
    @Select("""
            SELECT i.sku_id, COALESCE(SUM(i.quantity), 0) AS quantity
            FROM oms_order_item i
            JOIN oms_order o ON o.id = i.order_id
            WHERE i.deleted = 0 AND o.deleted = 0
              AND o.pay_time IS NOT NULL
              AND o.pay_time >= #{from} AND o.pay_time < #{to}
            GROUP BY i.sku_id
            """)
    List<SkuSalesRow> sumPaidQuantityBySku(@Param("from") LocalDateTime from,
                                           @Param("to") LocalDateTime to);

    /**
     * 未配置启用规则、且可售不超过阈值的 SKU 数（预览页「未配置规则的低库存 SKU」提示用）。
     */
    @Select("""
            SELECT COUNT(*)
            FROM pms_sku s
            JOIN pms_spu p ON p.id = s.spu_id
            WHERE s.deleted = 0 AND p.deleted = 0 AND s.status = 1
              AND (s.stock - s.locked_stock) <= #{threshold}
              AND NOT EXISTS (
                  SELECT 1 FROM pms_replenish_rule r
                  WHERE r.sku_id = s.id AND r.deleted = 0 AND r.enabled = 1
              )
            """)
    int countLowStockWithoutRule(@Param("threshold") int threshold);
}
