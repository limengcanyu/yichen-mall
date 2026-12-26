package com.yichen.mall.replenish.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 供应商对账的只读跨表查询（M60）。
 *
 * <p>五个件数全部来自既有列：到货 {@code arrived_qty}、入库 {@code qualified_qty + conceded_qty}、
 * 拒收 {@code rejected_qty}、已退 {@code returned_qty}（M59 额度唯一计数列）、
 * 待退 {@code rejected_qty − returned_qty}（Service 现算，不落列）。
 *
 * <p><b>不 join 退货单</b>：M59 已把「已退件数」收敛到 {@code returned_qty}，再 join
 * {@code pms_purchase_return} 就是第二套口径，还会把已取消的退货单算进来。
 *
 * <p><b>金额（M61）</b>：单价取 {@code pms_replenish_order_item.cost_price}（生成时快照，不是 SKU 现值），
 * 缺价的行金额为 {@code NULL} 并计入 {@code missing_cost_count}。聚合层用 {@code SUM(qty * price)}：
 * 件数是整数、价已是 2 位小数，乘出来仍是 2 位，与 Java 侧 {@code PurchaseAmounts.amountOf} 数学等价
 * （逐行金额在 Java 算、聚合在 SQL 算，两边不会有舍入差）。
 *
 * <p>租户条件由 {@code TenantLineInnerInterceptor} 自动追加到语句里的每一张表，这里不写 tenant 条件。
 * {@code supplierId} 约定：{@code null} 全部、{@code 0} 只看「未指定供应商」组、其余按 id 过滤。
 */
@Mapper
public interface SupplierReconcileQueryMapper {

    /** 供应商维度的 dto 行：CSV 导出的编码回填用。 */
    @Select("""
            SELECT id, code, name
            FROM pms_supplier
            WHERE deleted = 0
            """)
    List<SupplierCodeRow> selectSupplierCodes();

    /** 供应商是否存在（启用/停用都算存在；防越权传任意 id）。 */
    @Select("""
            SELECT COUNT(*)
            FROM pms_supplier
            WHERE id = #{id} AND deleted = 0
            """)
    long countSupplier(@Param("id") Long id);

    /**
     * 按供应商汇总：窗口内每条到货明细行归到其补货单的供应商快照上。
     *
     * <p>排序固定 {@code supplier_id} 升序（未指定为 NULL 排最前），业务排序在 Service 里做——
     * 「拒收 desc → 到货 desc → 未指定最后」是口径，写在 Java 里才可单测。
     */
    @Select("""
            <script>
            SELECT o.supplier_id AS supplier_id,
                   MAX(o.supplier_name) AS supplier_name,
                   COALESCE(SUM(i.arrived_qty), 0) AS arrived_qty,
                   COALESCE(SUM(i.qualified_qty + i.conceded_qty), 0) AS received_qty,
                   COALESCE(SUM(i.rejected_qty), 0) AS rejected_qty,
                   COALESCE(SUM(i.returned_qty), 0) AS returned_qty,
                   COUNT(DISTINCT r.id) AS receipt_count,
                   COUNT(DISTINCT o.id) AS order_count,
                   COUNT(DISTINCT i.sku_id) AS sku_count,
                   SUM(CASE WHEN oi.cost_price IS NOT NULL
                            THEN (i.qualified_qty + i.conceded_qty) * oi.cost_price END) AS received_amount,
                   SUM(CASE WHEN oi.cost_price IS NOT NULL
                            THEN i.rejected_qty * oi.cost_price END) AS rejected_amount,
                   SUM(CASE WHEN oi.cost_price IS NOT NULL
                            THEN i.returned_qty * oi.cost_price END) AS returned_amount,
                   SUM(CASE WHEN oi.cost_price IS NULL THEN 1 ELSE 0 END) AS missing_cost_count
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
            <if test="keyword != null and keyword != ''">AND o.supplier_name LIKE CONCAT('%', #{keyword}, '%')</if>
            GROUP BY o.supplier_id
            ORDER BY o.supplier_id
            </script>
            """)
    List<SupplierReconcileRow> summarize(@Param("from") LocalDateTime from,
                                         @Param("to") LocalDateTime to,
                                         @Param("supplierId") Long supplierId,
                                         @Param("keyword") String keyword);

    /** 明细总行数（导出护栏与分页 total 共用）。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM pms_replenish_receipt_item i
            JOIN pms_replenish_receipt r ON r.id = i.receipt_id
            JOIN pms_replenish_order o ON o.id = r.order_id
            WHERE i.deleted = 0 AND r.deleted = 0 AND o.deleted = 0
              AND r.created_at &gt;= #{from} AND r.created_at &lt; #{to}
            <if test="supplierId != null">
                <choose>
                    <when test="supplierId == 0">AND o.supplier_id IS NULL</when>
                    <otherwise>AND o.supplier_id = #{supplierId}</otherwise>
                </choose>
            </if>
            <if test="keyword != null and keyword != ''">AND o.supplier_name LIKE CONCAT('%', #{keyword}, '%')</if>
            <if test="skuNo != null and skuNo != ''">AND i.sku_no = #{skuNo}</if>
            </script>
            """)
    long countDetails(@Param("from") LocalDateTime from,
                      @Param("to") LocalDateTime to,
                      @Param("supplierId") Long supplierId,
                      @Param("keyword") String keyword,
                      @Param("skuNo") String skuNo);

    /**
     * 逐到货明细行，{@code 到货时间 desc, receipt_id desc, item_id asc} 保证翻页稳定。
     * 分页由调用方算 offset（与 M32 会员列表同法）。
     */
    @Select("""
            <script>
            SELECT i.id AS item_id,
                   r.receipt_no AS receipt_no,
                   r.created_at AS receipt_created_at,
                   o.replenish_no AS replenish_no,
                   o.supplier_id AS supplier_id,
                   o.supplier_name AS supplier_name,
                   i.sku_id AS sku_id,
                   i.sku_no AS sku_no,
                   i.sku_name AS sku_name,
                   i.arrived_qty AS arrived_qty,
                   i.qualified_qty + i.conceded_qty AS received_qty,
                   i.rejected_qty AS rejected_qty,
                   i.returned_qty AS returned_qty,
                   oi.cost_price AS unit_price,
                   CASE WHEN oi.cost_price IS NOT NULL
                        THEN (i.qualified_qty + i.conceded_qty) * oi.cost_price END AS received_amount,
                   CASE WHEN oi.cost_price IS NOT NULL
                        THEN i.rejected_qty * oi.cost_price END AS rejected_amount,
                   CASE WHEN oi.cost_price IS NOT NULL
                        THEN i.returned_qty * oi.cost_price END AS returned_amount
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
            <if test="keyword != null and keyword != ''">AND o.supplier_name LIKE CONCAT('%', #{keyword}, '%')</if>
            <if test="skuNo != null and skuNo != ''">AND i.sku_no = #{skuNo}</if>
            ORDER BY r.created_at DESC, r.id DESC, i.id ASC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<SupplierReconcileDetailRow> selectDetails(@Param("from") LocalDateTime from,
                                                   @Param("to") LocalDateTime to,
                                                   @Param("supplierId") Long supplierId,
                                                   @Param("keyword") String keyword,
                                                   @Param("skuNo") String skuNo,
                                                   @Param("limit") long limit,
                                                   @Param("offset") long offset);
}
