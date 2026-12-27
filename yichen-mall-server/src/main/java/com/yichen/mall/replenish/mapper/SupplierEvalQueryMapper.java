package com.yichen.mall.replenish.mapper;

import com.yichen.mall.replenish.dto.SupplierEvalRows;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 供应商交付绩效（M69）的只读查询。
 *
 * <p>三条 SQL 的分工：
 * <ol>
 *   <li>{@link #selectDeliveredOrders} —— <b>逐单</b>，及时性（准时 / 超期 / 交付周期）的最小单元。
 *       首到货取<b>全量</b> {@code MIN(created_at)}，再按窗口筛，避免「上月末到货、本月补到」被判成本月首到货；</li>
 *   <li>{@link #selectPendingBySupplier} —— <b>在途</b>，已下单且一条到货都没有，不进准时率分母；</li>
 *   <li>{@link #selectMonthlyQuantities} —— <b>分月</b>，与 M60 同源的窗口内明细口径。</li>
 * </ol>
 *
 * <p><b>供应商级件数与金额不在这里算</b>：直接调 {@code SupplierReconcileQueryMapper.summarize}，
 * 两条 SQL 算同一批数字就会漂移，绩效页的件数必须与对账页完全相等。
 *
 * <p>{@code supplierId} 约定同 M60：{@code null} 全部、{@code 0} 只看「未指定供应商」组、其余按 id 过滤。
 * 租户条件由 {@code TenantLineInnerInterceptor} 自动追加到语句里的每一张表（含子查询），这里不写 tenant 条件。
 */
@Mapper
public interface SupplierEvalQueryMapper {

    /**
     * 窗口内「首到货落在窗口里」的补货单，带该单全量的件数与入库金额。
     *
     * <p>参与条件：{@code deleted = 0} 且 {@code status IN (1,3,4)}（待下单/已取消不算采购）
     * 且 {@code ordered_at IS NOT NULL}（没标记下单就没有交付周期起点）。
     *
     * <p>件数与金额走 {@code LEFT JOIN} 聚合子查询：{@code arrived_qty} 用 {@code COALESCE 0}，
     * 金额保持 {@code NULL} 语义（缺价行不计入，与 M61「空 ≠ 0」一致）。
     *
     * <p>排序 {@code first_arrived_at desc, id desc}，详情页直接复用。
     */
    @Select("""
            <script>
            SELECT o.id AS order_id,
                   o.replenish_no AS replenish_no,
                   o.supplier_id AS supplier_id,
                   o.supplier_name AS supplier_name,
                   o.ordered_at AS ordered_at,
                   o.expected_date AS expected_date,
                   a.first_arrived_at AS first_arrived_at,
                   COALESCE(q.arrived_qty, 0) AS arrived_qty,
                   COALESCE(q.received_qty, 0) AS received_qty,
                   COALESCE(q.rejected_qty, 0) AS rejected_qty,
                   q.received_amount AS received_amount
            FROM pms_replenish_order o
            JOIN (
                SELECT r.order_id AS order_id, MIN(r.created_at) AS first_arrived_at
                FROM pms_replenish_receipt r
                WHERE r.deleted = 0
                GROUP BY r.order_id
            ) a ON a.order_id = o.id
            LEFT JOIN (
                SELECT r2.order_id AS order_id,
                       SUM(i2.arrived_qty) AS arrived_qty,
                       SUM(i2.qualified_qty + i2.conceded_qty) AS received_qty,
                       SUM(i2.rejected_qty) AS rejected_qty,
                       SUM(CASE WHEN oi2.cost_price IS NOT NULL
                                THEN (i2.qualified_qty + i2.conceded_qty) * oi2.cost_price END) AS received_amount
                FROM pms_replenish_receipt_item i2
                JOIN pms_replenish_receipt r2 ON r2.id = i2.receipt_id
                LEFT JOIN pms_replenish_order_item oi2 ON oi2.id = i2.order_item_id AND oi2.deleted = 0
                WHERE i2.deleted = 0 AND r2.deleted = 0
                GROUP BY r2.order_id
            ) q ON q.order_id = o.id
            WHERE o.deleted = 0 AND o.status IN (1, 3, 4) AND o.ordered_at IS NOT NULL
              AND a.first_arrived_at &gt;= #{from} AND a.first_arrived_at &lt; #{to}
            <if test="supplierId != null">
                <choose>
                    <when test="supplierId == 0">AND o.supplier_id IS NULL</when>
                    <otherwise>AND o.supplier_id = #{supplierId}</otherwise>
                </choose>
            </if>
            ORDER BY a.first_arrived_at DESC, o.id DESC
            </script>
            """)
    List<SupplierEvalRows.EvalOrderRow> selectDeliveredOrders(@Param("from") LocalDateTime from,
                                                              @Param("to") LocalDateTime to,
                                                              @Param("supplierId") Long supplierId);

    /**
     * 在途单数（**当前**状态，不受统计区间影响）：已下单/部分到货但一条到货记录都没有。
     *
     * <p>用 {@code NOT EXISTS} 而不是 {@code LEFT JOIN ... IS NULL}：后者在责任田上有明细时会屏蔽索引。
     */
    @Select("""
            <script>
            SELECT o.supplier_id AS supplier_id,
                   MAX(o.supplier_name) AS supplier_name,
                   COUNT(*) AS pending_count
            FROM pms_replenish_order o
            WHERE o.deleted = 0 AND o.status IN (1, 3) AND o.ordered_at IS NOT NULL
              AND NOT EXISTS (
                  SELECT 1 FROM pms_replenish_receipt r
                  WHERE r.order_id = o.id AND r.deleted = 0
              )
            <if test="supplierId != null">
                <choose>
                    <when test="supplierId == 0">AND o.supplier_id IS NULL</when>
                    <otherwise>AND o.supplier_id = #{supplierId}</otherwise>
                </choose>
            </if>
            GROUP BY o.supplier_id
            </script>
            """)
    List<SupplierEvalRows.PendingRow> selectPendingBySupplier(@Param("supplierId") Long supplierId);

    /**
     * 分月件数与入库金额：与 M60 同源（窗口内的到货明细行按自然月归集），
     * 所以「各月之和 = 供应商行的件数」，不会出现两套口径。
     */
    @Select("""
            <script>
            SELECT DATE_FORMAT(r.created_at, '%Y-%m') AS month,
                   COALESCE(SUM(i.arrived_qty), 0) AS arrived_qty,
                   COALESCE(SUM(i.qualified_qty + i.conceded_qty), 0) AS received_qty,
                   COALESCE(SUM(i.rejected_qty), 0) AS rejected_qty,
                   SUM(CASE WHEN oi.cost_price IS NOT NULL
                            THEN (i.qualified_qty + i.conceded_qty) * oi.cost_price END) AS received_amount
            FROM pms_replenish_receipt_item i
            JOIN pms_replenish_receipt r ON r.id = i.receipt_id
            JOIN pms_replenish_order o ON o.id = r.order_id
            LEFT JOIN pms_replenish_order_item oi ON oi.id = i.order_item_id AND oi.deleted = 0
            WHERE i.deleted = 0 AND r.deleted = 0 AND o.deleted = 0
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
    List<SupplierEvalRows.MonthQtyRow> selectMonthlyQuantities(@Param("from") LocalDateTime from,
                                                              @Param("to") LocalDateTime to,
                                                              @Param("supplierId") Long supplierId);
}
