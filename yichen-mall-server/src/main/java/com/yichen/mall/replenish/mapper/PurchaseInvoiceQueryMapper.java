package com.yichen.mall.replenish.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 采购发票的只读查询（M77）。
 *
 * <p><b>金额口径不写第二份</b>：入库金额直接复用 {@link PayableQueryMapper#RECEIPT_FROM}
 * （到货单 + 账期 → 应付金额 = {@code Σ (qualified + conceded) × 下单快照成本价}），
 * 本接口只在它后面追加一段「已开票」派生表 {@link #INVOICE_JOIN}，
 * 因此「待开票额 = 入库金额 − 已开票额」与 M71 的应付金额、M61 的到货金额必然是同一个数。
 *
 * <p><b>已开票只认有效发票</b>：{@code pms_purchase_invoice.status = 1}，作废后额度自动释放，
 * 与 M71「已付只认 {@code status = 0}」是同一范式（只改状态、不删行）。
 *
 * <p><b>缺价即 null</b>：入库明细有一行没成本价，整张到货单金额为 {@code null}，
 * 这类单<b>不出现在可开票清单里</b>（开多少都是猜的），另给出 {@code pendingCostCount} 提示。
 *
 * <p>租户条件由 {@code TenantLineInnerInterceptor} 自动追加，这里不写 tenant 条件。
 * {@code supplierId} 约定同 M71：{@code null} 全部、{@code 0} 只看「未指定供应商」。
 */
@Mapper
public interface PurchaseInvoiceQueryMapper {

    /** 已开票额派生表（只算有效发票）：挂在 {@code RECEIPT_FROM} 后面，别名 {@code f}。 */
    String INVOICE_JOIN = """
            LEFT JOIN (SELECT ii.receipt_id AS receipt_id, SUM(ii.invoice_amount) AS invoiced
                       FROM pms_purchase_invoice_item ii
                       JOIN pms_purchase_invoice inv
                         ON inv.id = ii.invoice_id AND inv.deleted = 0 AND inv.status = 1
                       WHERE ii.deleted = 0
                       GROUP BY ii.receipt_id) f ON f.receipt_id = v.id
            """;

    /** 到货单骨架 + 已开票：{@code v} 到货单、{@code o} 补货单、{@code a} 应付金额、{@code p} 已付、{@code f} 已开票。 */
    String OPEN_FROM = PayableQueryMapper.RECEIPT_FROM + INVOICE_JOIN;

    /** 可开票清单与合计共用的筛选（金额待补的单不进清单）。 */
    String OPEN_WHERE = """
            WHERE o.deleted = 0
              AND a.amount IS NOT NULL AND a.amount &gt; 0
              AND a.amount - COALESCE(f.invoiced, 0) &gt; 0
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
            """;

    /**
     * 票维度窗口汇总（M79 见票付款）：应付被有效发票覆盖了多少、还有多少没票、超 30 天没票的有多少。
     *
     * <p>筛选与 {@link PayableQueryMapper#selectPayables} 的窗口/供应商/关键词完全一致（不吃状态页签），
     * 因此它和同一筛选下 summary 的应付合计必定同源；{@code invoicedAmount} 逐张取
     * {@code min(应付, 已开票)}（多开的票不让它超过应付），{@code openAmount = max(应付 − 已开票, 0)}。
     */
    @Select("""
            <script>
            SELECT COALESCE(SUM(CASE WHEN a.amount IS NOT NULL
                                      THEN LEAST(a.amount, COALESCE(f.invoiced, 0)) ELSE 0 END), 0) AS invoiced_amount,
                   COALESCE(SUM(CASE WHEN a.amount IS NOT NULL
                                      THEN GREATEST(a.amount - COALESCE(f.invoiced, 0), 0) ELSE 0 END), 0)
                       AS open_amount,
                   COALESCE(SUM(CASE WHEN a.amount IS NULL OR COALESCE(f.invoiced, 0) &lt; a.amount
                                     THEN 1 ELSE 0 END), 0) AS open_count,
                   COALESCE(SUM(CASE WHEN a.amount IS NOT NULL
                                      AND COALESCE(f.invoiced, 0) &lt; a.amount
                                      AND v.arrived_at &lt; #{thirtyAgo}
                                     THEN a.amount - COALESCE(f.invoiced, 0) ELSE 0 END), 0) AS over30_amount,
                   COALESCE(SUM(CASE WHEN a.amount IS NOT NULL
                                      AND COALESCE(f.invoiced, 0) &lt; a.amount
                                      AND v.arrived_at &lt; #{thirtyAgo} THEN 1 ELSE 0 END), 0) AS over30_count
            """ + OPEN_FROM + """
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
            </script>
            """)
    GrIrRow selectReceiptInvoiceTotals(@Param("from") LocalDateTime from,
                                       @Param("to") LocalDateTime to,
                                       @Param("supplierId") Long supplierId,
                                       @Param("keyword") String keyword,
                                       @Param("thirtyAgo") LocalDateTime thirtyAgo);

    /**
     * 每张到货单最近一张有效发票的票号（M79 台账「发票」列）：同一张单多张票时取 {@code inv.id} 最大的一张。
     *
     * <p>返回可能有多行，由 Service 按到货单取首条（不用窗口函数，保持 MySQL 5.7 兼容）。
     */
    @Select("""
            <script>
            SELECT ii.receipt_id AS receipt_id, inv.invoice_no AS invoice_no
            FROM pms_purchase_invoice_item ii
            JOIN pms_purchase_invoice inv
              ON inv.id = ii.invoice_id AND inv.deleted = 0 AND inv.status = 1
            WHERE ii.deleted = 0
              AND ii.receipt_id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY ii.receipt_id ASC, inv.id DESC, ii.id DESC
            </script>
            """)
    List<ReceiptInvoiceNoRow> selectReceiptInvoiceNos(@Param("ids") Collection<Long> ids);

    /**
     * 可开票到货单：按到货时间升序（先到的先开票），最多 {@code limit} 条。
     *
     * <p>列顺序与 {@link OpenReceiptRow} 严格一致（record 位置映射，别名不参与）。
     */
    @Select("""
            <script>
            SELECT v.id AS receipt_id,
                   v.receipt_no AS receipt_no,
                   v.arrived_at AS arrived_at,
                   o.supplier_id AS supplier_id,
                   o.supplier_name AS supplier_name,
                   a.amount AS payable_amount,
                   COALESCE(f.invoiced, 0) AS invoiced_amount,
                   a.amount - COALESCE(f.invoiced, 0) AS open_amount,
                   a.missing AS missing_cost_rows
            """ + OPEN_FROM + OPEN_WHERE + """
            ORDER BY v.arrived_at ASC, v.id ASC
            LIMIT #{limit}
            </script>
            """)
    List<OpenReceiptRow> selectOpenReceipts(@Param("supplierId") Long supplierId,
                                            @Param("keyword") String keyword,
                                            @Param("limit") int limit);

    /** 可开票合计（与清单同一筛选）：张数、待开票额、金额待补张数。 */
    @Select("""
            <script>
            SELECT COUNT(*) AS receipt_count,
                   COALESCE(SUM(a.amount - COALESCE(f.invoiced, 0)), 0) AS open_amount,
                   COALESCE(SUM(CASE WHEN a.amount IS NULL THEN 1 ELSE 0 END), 0) AS pending_cost_count
            """ + OPEN_FROM + """
            WHERE o.deleted = 0
              AND (a.amount IS NULL OR a.amount &gt; 0)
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
            </script>
            """)
    OpenReceiptTotalsRow openReceiptTotals(@Param("supplierId") Long supplierId,
                                           @Param("keyword") String keyword);

    /**
     * 指定到货单的开票口径（登记额度校验 / 详情「开票前待开」共用）。
     *
     * <p>含金额待补的单（{@code payable_amount} 为 null），由 Service 决定怎么报错。
     */
    @Select("""
            <script>
            SELECT v.id AS receipt_id,
                   v.receipt_no AS receipt_no,
                   o.supplier_id AS supplier_id,
                   a.amount AS payable_amount,
                   COALESCE(f.invoiced, 0) AS invoiced_amount,
                   a.missing AS missing_cost_rows
            """ + OPEN_FROM + """
            WHERE o.deleted = 0
              AND v.id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<ReceiptAmountRow> selectReceiptAmounts(@Param("ids") Collection<Long> ids);

    /** 区间汇总：有效发票张数与三个金额（都是基本类型，逐列 COALESCE）。 */
    @Select("""
            SELECT COUNT(*) AS invoice_count,
                   COALESCE(SUM(amount), 0) AS amount,
                   COALESCE(SUM(tax_amount), 0) AS tax_amount,
                   COALESCE(SUM(total_amount), 0) AS total_amount
            FROM pms_purchase_invoice
            WHERE deleted = 0
              AND status = 1
              AND invoice_date >= #{from} AND invoice_date <= #{to}
            """)
    InvoiceSummaryRow selectSummary(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** 区间内有效发票覆盖到的到货单数（去重，跨供应商合并计算）。 */
    @Select("""
            SELECT COUNT(DISTINCT ii.receipt_id)
            FROM pms_purchase_invoice_item ii
            JOIN pms_purchase_invoice inv
              ON inv.id = ii.invoice_id AND inv.deleted = 0 AND inv.status = 1
            WHERE ii.deleted = 0
              AND inv.invoice_date >= #{from} AND inv.invoice_date <= #{to}
            """)
    long selectReceiptCount(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** 同租户同供应商下「同号有效发票」的现存张数（作废后可重登同号）。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM pms_purchase_invoice
            WHERE deleted = 0 AND status = 1 AND invoice_no = #{invoiceNo}
            <choose>
                <when test="supplierId == null">AND supplier_id IS NULL</when>
                <otherwise>AND supplier_id = #{supplierId}</otherwise>
            </choose>
            <if test="excludeId != null">AND id &lt;&gt; #{excludeId}</if>
            </script>
            """)
    long countActiveInvoiceNo(@Param("supplierId") Long supplierId,
                             @Param("invoiceNo") String invoiceNo,
                             @Param("excludeId") Long excludeId);

    /** 区间内「含价差」的到货单数：累计开票额 ≠ 入库金额（超开或欠开），只统计两边都算得出的单。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM (SELECT v.id AS id,
                         a.amount AS payable,
                         COALESCE(f.invoiced, 0) AS invoiced
            """ + OPEN_FROM + """
                  WHERE o.deleted = 0 AND a.amount IS NOT NULL AND a.amount &gt; 0
            <if test="supplierId != null">
                <choose>
                    <when test="supplierId == 0">AND o.supplier_id IS NULL</when>
                    <otherwise>AND o.supplier_id = #{supplierId}</otherwise>
                </choose>
            </if>
                  ) t
            WHERE t.invoiced &lt;&gt; t.payable
            </script>
            """)
    long countDiffReceipts(@Param("supplierId") Long supplierId);

    /** 价差合计（带号：超开为正、欠开为负），口径同上一条。 */
    @Select("""
            <script>
            SELECT COALESCE(SUM(t.invoiced - t.payable), 0)
            FROM (SELECT v.id AS id,
                         a.amount AS payable,
                         COALESCE(f.invoiced, 0) AS invoiced
            """ + OPEN_FROM + """
                  WHERE o.deleted = 0 AND a.amount IS NOT NULL AND a.amount &gt; 0
            <if test="supplierId != null">
                <choose>
                    <when test="supplierId == 0">AND o.supplier_id IS NULL</when>
                    <otherwise>AND o.supplier_id = #{supplierId}</otherwise>
                </choose>
            </if>
                  ) t
            WHERE t.invoiced &lt;&gt; t.payable
            </script>
            """)
    BigDecimal sumDiffAmount(@Param("supplierId") Long supplierId);
}
