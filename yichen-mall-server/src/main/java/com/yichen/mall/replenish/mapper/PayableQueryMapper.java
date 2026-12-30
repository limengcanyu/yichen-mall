package com.yichen.mall.replenish.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 应付台账的只读查询（M71）。
 *
 * <p><b>一条应付 = 一张到货单</b>，金额与 M61 完全同源：{@code Σ (qualified_qty + conceded_qty) × cost_price}，
 * 单价取 {@code pms_replenish_order_item.cost_price}（下单快照，不是 SKU 现值）。件数是整数、价已是 2 位小数，
 * 乘出来仍是 2 位，与 Java 侧 {@code PurchaseAmounts} 数学等价（论证在 {@code SupplierReconcileQueryMapper}）。
 *
 * <p><b>缺价不当作 0</b>：只要有一行入库明细没成本价，整张到货单的金额就是 {@code NULL}（与 M61 的
 * {@code totalOf}「任一行缺价即 null」一致，不给部分和）；缺价行数另用 {@code missing_cost_rows} 给出，
 * 供页面提示「N 行缺价」。全拒收单（没有任何入库件）金额为 0，不进应付列表。
 *
 * <p><b>已付只认有效付款单</b>：{@code pms_payment.status = 0}，撤销后金额自然回落。
 *
 * <p><b>今天由调用方传入</b>（{@code today}）：逾期与账龄都用 {@code DATEDIFF(today, due_date)}，
 * 不让 SQL 读 {@code CURDATE()}，否则口径受数据库时区影响、也不可单测。
 *
 * <p><b>口径只写一遍</b>：{@link #RECEIPT_FROM} 把「到货单 + 账号期 → 到期日」「应付金额」「已付金额」
 * 三块派生表收成一份，列表 / 计数 / 汇总 / 详情四语句共用它；改金额口径只改那一段。
 *
 * <p>租户条件由 {@code TenantLineInnerInterceptor} 自动追加，这里不写 tenant 条件。
 * {@code supplierId} 约定：{@code null} 全部、{@code 0} 只看「未指定供应商」组、其余按 id 过滤。
 */
@Mapper
public interface PayableQueryMapper {

    /**
     * 应付的取数骨架：{@code v} 到货单与到期日、{@code a} 应付金额与缺价行数、{@code p} 已付合计。
     *
     * <p>到期日 = 到货日 + 快照账期（{@code payment_days} 为空的历史单按 30 天）。
     * 拼进 {@code @Select} 时单独占一行（文本块里不能在行中间拼常量）。
     */
    String RECEIPT_FROM = """
            FROM (SELECT r.id AS id,
                         r.receipt_no AS receipt_no,
                         r.replenish_no AS replenish_no,
                         r.order_id AS order_id,
                         r.created_at AS arrived_at,
                         COALESCE(r.payment_days, 30) AS payment_days,
                         DATE_ADD(DATE(r.created_at), INTERVAL COALESCE(r.payment_days, 30) DAY) AS due_date
                  FROM pms_replenish_receipt r
                  WHERE r.deleted = 0) v
            JOIN pms_replenish_order o ON o.id = v.order_id
            JOIN (SELECT x.receipt_id AS receipt_id,
                         x.missing AS missing,
                         CASE WHEN x.missing = 0 THEN COALESCE(x.raw_amount, 0) END AS amount
                  FROM (SELECT i.receipt_id AS receipt_id,
                               SUM(CASE WHEN (i.qualified_qty + i.conceded_qty) > 0 AND oi.cost_price IS NULL
                                        THEN 1 ELSE 0 END) AS missing,
                               SUM((i.qualified_qty + i.conceded_qty) * oi.cost_price) AS raw_amount
                        FROM pms_replenish_receipt_item i
                        LEFT JOIN pms_replenish_order_item oi ON oi.id = i.order_item_id AND oi.deleted = 0
                        WHERE i.deleted = 0
                        GROUP BY i.receipt_id) x) a ON a.receipt_id = v.id
            LEFT JOIN (SELECT pi.receipt_id AS receipt_id, SUM(pi.amount) AS paid
                       FROM pms_payment_item pi
                       JOIN pms_payment pm ON pm.id = pi.payment_id AND pm.deleted = 0 AND pm.status = 0
                       WHERE pi.deleted = 0
                       GROUP BY pi.receipt_id) p ON p.receipt_id = v.id
            """;

    /** 应付视图的公共筛选（列表与计数共用）：窗口按到货时间 + 供应商 + 关键词 + 状态 + 全拒收单剔除。 */
    String LIST_WHERE = """
            WHERE o.deleted = 0
              AND v.arrived_at &gt;= #{from} AND v.arrived_at &lt; #{to}
              AND (a.amount IS NULL OR a.amount &lt;&gt; 0)
            <if test="supplierId != null">
                <choose>
                    <when test="supplierId == 0">AND o.supplier_id IS NULL</when>
                    <otherwise>AND o.supplier_id = #{supplierId}</otherwise>
                </choose>
            </if>
            <if test="keyword != null and keyword != ''">
                AND (v.receipt_no LIKE CONCAT('%', #{keyword}, '%')
                     OR o.supplier_name LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="status != null">
                AND (CASE WHEN a.amount IS NULL THEN 4
                          WHEN COALESCE(p.paid, 0) &lt;= 0 THEN 0
                          WHEN COALESCE(p.paid, 0) &lt; a.amount THEN 1
                          ELSE 2 END) = #{status}
            </if>
            """;

    /**
     * 应付列表：{@code 逾期在前（逾期天数 desc）→ 到期日 asc → ID asc}。
     *
     * <p>逾期判定与 Java 侧同一口径：{@code due_date < today 且 amount − paid > 0}；
     * 金额待补的单（amount 为空）不参与逾期排序（还没算出欠多少）。
     */
    @Select("""
            <script>
            SELECT v.id AS receipt_id,
                   v.receipt_no AS receipt_no,
                   v.replenish_no AS replenish_no,
                   o.supplier_id AS supplier_id,
                   o.supplier_name AS supplier_name,
                   v.arrived_at AS arrived_at,
                   v.payment_days AS payment_days,
                   v.due_date AS due_date,
                   a.amount AS payable_amount,
                   COALESCE(p.paid, 0) AS paid_amount,
                   a.missing AS missing_cost_rows
            """ + RECEIPT_FROM + LIST_WHERE + """
            ORDER BY (CASE WHEN a.amount IS NOT NULL AND a.amount - COALESCE(p.paid, 0) &gt; 0
                            AND v.due_date &lt; #{today} THEN 0 ELSE 1 END) ASC,
                     (CASE WHEN a.amount IS NOT NULL AND a.amount - COALESCE(p.paid, 0) &gt; 0
                            AND v.due_date &lt; #{today}
                           THEN DATEDIFF(#{today}, v.due_date) END) DESC,
                     v.due_date ASC,
                     v.id ASC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<PayableRow> selectPayables(@Param("from") LocalDateTime from,
                                    @Param("to") LocalDateTime to,
                                    @Param("supplierId") Long supplierId,
                                    @Param("status") Integer status,
                                    @Param("keyword") String keyword,
                                    @Param("today") LocalDate today,
                                    @Param("limit") long limit,
                                    @Param("offset") long offset);

    /** 应付列表总行数（与列表同一筛选口径）。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            """ + RECEIPT_FROM + LIST_WHERE + """
            </script>
            """)
    long countPayables(@Param("from") LocalDateTime from,
                       @Param("to") LocalDateTime to,
                       @Param("supplierId") Long supplierId,
                       @Param("status") Integer status,
                       @Param("keyword") String keyword);

    /** 单张到货单的应付行（详情与登记付款预检共用；不存在返回 null）。 */
    @Select("""
            SELECT v.id AS receipt_id,
                   v.receipt_no AS receipt_no,
                   v.replenish_no AS replenish_no,
                   o.supplier_id AS supplier_id,
                   o.supplier_name AS supplier_name,
                   v.arrived_at AS arrived_at,
                   v.payment_days AS payment_days,
                   v.due_date AS due_date,
                   a.amount AS payable_amount,
                   COALESCE(p.paid, 0) AS paid_amount,
                   a.missing AS missing_cost_rows
            """ + RECEIPT_FROM + """
            WHERE o.deleted = 0 AND v.id = #{receiptId}
            """)
    PayableRow selectPayable(@Param("receiptId") Long receiptId);

    /**
     * 供应商维度汇总（summary 的排行与总计）：与列表同一金额口径，按供应商聚合。
     *
     * <p>五个账龄桶只统计未付金额：{@code 未到期} / {@code 0-30} / {@code 31-60} / {@code 61-90} / {@code 90+}，
     * 按「今天 − 到期日」分桶，合计恒等于 {@code unpaid_amount}。
     */
    @Select("""
            <script>
            SELECT o.supplier_id AS supplier_id,
                   MAX(o.supplier_name) AS supplier_name,
                   COALESCE(SUM(a.amount), 0) AS payable_amount,
                   COALESCE(SUM(COALESCE(p.paid, 0)), 0) AS paid_amount,
                   COALESCE(SUM(a.amount - COALESCE(p.paid, 0)), 0) AS unpaid_amount,
                   COALESCE(SUM(CASE WHEN a.amount - COALESCE(p.paid, 0) &gt; 0
                                      AND v.due_date &lt; #{today}
                                     THEN a.amount - COALESCE(p.paid, 0) ELSE 0 END), 0) AS overdue_amount,
                   SUM(CASE WHEN a.amount - COALESCE(p.paid, 0) &gt; 0
                             AND v.due_date &lt; #{today} THEN 1 ELSE 0 END) AS overdue_count,
                   MAX(CASE WHEN a.amount - COALESCE(p.paid, 0) &gt; 0
                             AND v.due_date &lt; #{today}
                            THEN DATEDIFF(#{today}, v.due_date) END) AS max_overdue_days,
                   COUNT(*) AS receipt_count,
                   SUM(CASE WHEN a.amount IS NULL THEN 1 ELSE 0 END) AS pending_cost_count,
                   COALESCE(SUM(CASE WHEN a.amount - COALESCE(p.paid, 0) &gt; 0
                                      AND v.due_date &gt;= #{today}
                                     THEN a.amount - COALESCE(p.paid, 0) ELSE 0 END), 0) AS not_due,
                   COALESCE(SUM(CASE WHEN a.amount - COALESCE(p.paid, 0) &gt; 0
                                      AND v.due_date &lt; #{today}
                                      AND DATEDIFF(#{today}, v.due_date) &lt;= 30
                                     THEN a.amount - COALESCE(p.paid, 0) ELSE 0 END), 0) AS d0to30,
                   COALESCE(SUM(CASE WHEN a.amount - COALESCE(p.paid, 0) &gt; 0
                                      AND DATEDIFF(#{today}, v.due_date) &gt; 30
                                      AND DATEDIFF(#{today}, v.due_date) &lt;= 60
                                     THEN a.amount - COALESCE(p.paid, 0) ELSE 0 END), 0) AS d31to60,
                   COALESCE(SUM(CASE WHEN a.amount - COALESCE(p.paid, 0) &gt; 0
                                      AND DATEDIFF(#{today}, v.due_date) &gt; 60
                                      AND DATEDIFF(#{today}, v.due_date) &lt;= 90
                                     THEN a.amount - COALESCE(p.paid, 0) ELSE 0 END), 0) AS d61to90,
                   COALESCE(SUM(CASE WHEN a.amount - COALESCE(p.paid, 0) &gt; 0
                                      AND DATEDIFF(#{today}, v.due_date) &gt; 90
                                     THEN a.amount - COALESCE(p.paid, 0) ELSE 0 END), 0) AS d90plus
            """ + RECEIPT_FROM + """
            WHERE o.deleted = 0
              AND v.arrived_at &gt;= #{from} AND v.arrived_at &lt; #{to}
              AND (a.amount IS NULL OR a.amount &lt;&gt; 0)
            <if test="supplierId != null">
                <choose>
                    <when test="supplierId == 0">AND o.supplier_id IS NULL</when>
                    <otherwise>AND o.supplier_id = #{supplierId}</otherwise>
                </choose>
            </if>
            <if test="keyword != null and keyword != ''">AND o.supplier_name LIKE CONCAT('%', #{keyword}, '%')</if>
            GROUP BY o.supplier_id
            </script>
            """)
    List<PayableSupplierRow> summarize(@Param("from") LocalDateTime from,
                                       @Param("to") LocalDateTime to,
                                       @Param("supplierId") Long supplierId,
                                       @Param("keyword") String keyword,
                                       @Param("today") LocalDate today);

    /** 到货明细行（详情用）：{@code item_id asc}。 */
    @Select("""
            SELECT i.id AS item_id,
                   i.sku_id AS sku_id,
                   i.sku_no AS sku_no,
                   i.sku_name AS sku_name,
                   i.arrived_qty AS arrived_qty,
                   i.qualified_qty + i.conceded_qty AS received_qty,
                   i.rejected_qty AS rejected_qty,
                   oi.cost_price AS unit_price,
                   CASE WHEN oi.cost_price IS NOT NULL
                        THEN (i.qualified_qty + i.conceded_qty) * oi.cost_price END AS line_amount
            FROM pms_replenish_receipt_item i
            LEFT JOIN pms_replenish_order_item oi ON oi.id = i.order_item_id AND oi.deleted = 0
            WHERE i.deleted = 0 AND i.receipt_id = #{receiptId}
            ORDER BY i.id ASC
            """)
    List<PayableLineRow> selectLines(@Param("receiptId") Long receiptId);

    /** 冲某张到货单的付款记录（含已撤销），{@code paid_at desc, id desc}。 */
    @Select("""
            SELECT pm.id AS payment_id,
                   pm.payment_no AS payment_no,
                   pm.paid_at AS paid_at,
                   pi.amount AS amount,
                   pm.method AS method,
                   pm.status AS status,
                   pm.remark AS remark,
                   pm.voided_at AS voided_at,
                   pm.void_reason AS void_reason,
                   pm.created_by AS created_by
            FROM pms_payment_item pi
            JOIN pms_payment pm ON pm.id = pi.payment_id AND pm.deleted = 0
            WHERE pi.deleted = 0 AND pi.receipt_id = #{receiptId}
            ORDER BY pm.paid_at DESC, pm.id DESC
            """)
    List<ReceiptPaymentRow> selectReceiptPayments(@Param("receiptId") Long receiptId);

    /** 某张到货单的已付合计（只算有效付款单）；登记付款的二次校验用它。 */
    @Select("""
            SELECT COALESCE(SUM(pi.amount), 0)
            FROM pms_payment_item pi
            JOIN pms_payment pm ON pm.id = pi.payment_id AND pm.deleted = 0 AND pm.status = 0
            WHERE pi.deleted = 0 AND pi.receipt_id = #{receiptId}
            """)
    BigDecimal paidOf(@Param("receiptId") Long receiptId);

    /** 供应商简要信息（到货时快照账期、登记付款时快照名称）；供应商不存在返回 null。 */
    @Select("""
            SELECT id, name, payment_days, pay_requires_invoice
            FROM pms_supplier
            WHERE id = #{supplierId} AND deleted = 0
            """)
    SupplierBriefRow selectSupplierBrief(@Param("supplierId") Long supplierId);

    /** 供应商编码回填（summary 排行行带编码；复用 M60 的行结构）。 */
    @Select("""
            SELECT id, code, name
            FROM pms_supplier
            WHERE deleted = 0
            """)
    List<SupplierCodeRow> selectSupplierCodes();
}
