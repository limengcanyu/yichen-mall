package com.yichen.mall.replenish.mapper;

import com.yichen.mall.replenish.dto.SupplierQualityRows;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 供应商质量分级（M70）的只读查询。
 *
 * <p>三条 SQL 的分工：
 * <ol>
 *   <li>{@link #selectBySupplier} —— <b>按供应商聚合</b>三分件数、退货处理与入库金额；</li>
 *   <li>{@link #selectMonthly} —— <b>分月</b>三分件数（详情抽屉的趋势）；</li>
 *   <li>{@link #selectLines} —— <b>逐到货明细行</b>，详情清单与「质量最差」排行共用。</li>
 * </ol>
 *
 * <p><b>时间锚点 = 到货时间</b>（{@code pms_replenish_receipt.created_at}），与 M60 对账、M69 交付绩效一致；
 * 窗口内到货才统计，跨窗口的单只出现在它到货的那个窗口里。
 *
 * <p><b>主体是到货明细行</b>（不是单）：质量是件级事实，{@code arrived_qty = qualified + conceded + rejected}
 * 这条 M58 硬不变量只在明细行上成立。
 *
 * <p>{@code supplierId} 约定同 M60/M69：{@code null} 全部、{@code 0} 只看「未指定供应商」组、其余按 id 过滤。
 * 租户条件由 {@code TenantLineInnerInterceptor} 自动追加到语句里的每一张表（含子查询），这里不写 tenant 条件。
 */
@Mapper
public interface SupplierQualityQueryMapper {

    /**
     * 窗口内按供应商聚合的三分件数与金额。
     *
     * <p>{@code i.arrived_qty > 0} 是防御条件：{@code arrived_qty} 为 0 的行对质量率没有意义，
     * 还会把「0 件到货」的应到行混进样本量。
     *
     * <p>金额走 {@code LEFT JOIN pms_replenish_order_item}（M61 的 {@code cost_price} 快照）：
     * 明细行被逻辑删时 join 不上，按缺价处理（与 M61 的 {@code countMissingCost} 同口径）。
     */
    @Select("""
            <script>
            SELECT o.supplier_id AS supplier_id,
                   MAX(o.supplier_name) AS supplier_name,
                   COALESCE(SUM(i.arrived_qty), 0) AS arrived_qty,
                   COALESCE(SUM(i.qualified_qty), 0) AS qualified_qty,
                   COALESCE(SUM(i.conceded_qty), 0) AS conceded_qty,
                   COALESCE(SUM(i.rejected_qty), 0) AS rejected_qty,
                   COALESCE(SUM(i.returned_qty), 0) AS returned_qty,
                   SUM(CASE WHEN oi.cost_price IS NOT NULL
                            THEN (i.qualified_qty + i.conceded_qty) * oi.cost_price END) AS received_amount,
                   SUM(CASE WHEN oi.cost_price IS NULL AND (i.qualified_qty + i.conceded_qty) > 0
                            THEN 1 ELSE 0 END) AS missing_cost_rows
            FROM pms_replenish_receipt_item i
            JOIN pms_replenish_receipt r ON r.id = i.receipt_id
            JOIN pms_replenish_order o ON o.id = r.order_id
            LEFT JOIN pms_replenish_order_item oi ON oi.id = i.order_item_id AND oi.deleted = 0
            WHERE i.deleted = 0 AND r.deleted = 0 AND o.deleted = 0
              AND i.arrived_qty &gt; 0
              AND r.created_at &gt;= #{from} AND r.created_at &lt; #{to}
            <if test="supplierId != null">
                <choose>
                    <when test="supplierId == 0">AND o.supplier_id IS NULL</when>
                    <otherwise>AND o.supplier_id = #{supplierId}</otherwise>
                </choose>
            </if>
            GROUP BY o.supplier_id
            </script>
            """)
    List<SupplierQualityRows.SupplierQtyRow> selectBySupplier(@Param("from") LocalDateTime from,
                                                             @Param("to") LocalDateTime to,
                                                             @Param("supplierId") Long supplierId);

    /** 分月三分件数：与 {@link #selectBySupplier} 同一批行，所以「各月之和 = 供应商行」。 */
    @Select("""
            <script>
            SELECT DATE_FORMAT(r.created_at, '%Y-%m') AS month,
                   COALESCE(SUM(i.arrived_qty), 0) AS arrived_qty,
                   COALESCE(SUM(i.qualified_qty), 0) AS qualified_qty,
                   COALESCE(SUM(i.conceded_qty), 0) AS conceded_qty,
                   COALESCE(SUM(i.rejected_qty), 0) AS rejected_qty,
                   COALESCE(SUM(i.returned_qty), 0) AS returned_qty
            FROM pms_replenish_receipt_item i
            JOIN pms_replenish_receipt r ON r.id = i.receipt_id
            JOIN pms_replenish_order o ON o.id = r.order_id
            WHERE i.deleted = 0 AND r.deleted = 0 AND o.deleted = 0
              AND i.arrived_qty &gt; 0
              AND r.created_at &gt;= #{from} AND r.created_at &lt; #{to}
            <if test="supplierId != null">
                <choose>
                    <when test="supplierId == 0">AND o.supplier_id IS NULL</when>
                    <otherwise>AND o.supplier_id = #{supplierId}</otherwise>
                </choose>
            </if>
            GROUP BY DATE_FORMAT(r.created_at, '%Y-%m')
            ORDER BY month
            </script>
            """)
    List<SupplierQualityRows.MonthQualityRow> selectMonthly(@Param("from") LocalDateTime from,
                                                            @Param("to") LocalDateTime to,
                                                            @Param("supplierId") Long supplierId);

    /**
     * 逐到货明细行（不加 LIMIT，由 Service 截断：详情取该供应商最多 100 行、最差排行跨供应商取 N 条）。
     *
     * <p>排序 {@code rejected_qty desc, created_at desc, id desc}：先看拒收最多的，再看最近的。
     */
    @Select("""
            <script>
            SELECT r.replenish_no AS replenish_no,
                   o.supplier_id AS supplier_id,
                   o.supplier_name AS supplier_name,
                   i.sku_no AS sku_no,
                   i.sku_name AS sku_name,
                   r.created_at AS arrived_at,
                   i.arrived_qty AS arrived_qty,
                   i.qualified_qty AS qualified_qty,
                   i.conceded_qty AS conceded_qty,
                   i.rejected_qty AS rejected_qty,
                   i.returned_qty AS returned_qty,
                   CASE WHEN oi.cost_price IS NOT NULL
                        THEN (i.qualified_qty + i.conceded_qty) * oi.cost_price END AS amount
            FROM pms_replenish_receipt_item i
            JOIN pms_replenish_receipt r ON r.id = i.receipt_id
            JOIN pms_replenish_order o ON o.id = r.order_id
            LEFT JOIN pms_replenish_order_item oi ON oi.id = i.order_item_id AND oi.deleted = 0
            WHERE i.deleted = 0 AND r.deleted = 0 AND o.deleted = 0
              AND i.arrived_qty &gt; 0
              AND r.created_at &gt;= #{from} AND r.created_at &lt; #{to}
            <if test="supplierId != null">
                <choose>
                    <when test="supplierId == 0">AND o.supplier_id IS NULL</when>
                    <otherwise>AND o.supplier_id = #{supplierId}</otherwise>
                </choose>
            </if>
            ORDER BY i.rejected_qty DESC, r.created_at DESC, i.id DESC
            </script>
            """)
    List<SupplierQualityRows.QualityLineRow> selectLines(@Param("from") LocalDateTime from,
                                                         @Param("to") LocalDateTime to,
                                                         @Param("supplierId") Long supplierId);
}
