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

    /**
     * 已开票额派生表（只算有效发票）：挂在 {@code RECEIPT_FROM} 后面，别名 {@code f}。
     *
     * <p><b>M82：已开票额 = 票面 − 已红冲</b>（{@code invoice_amount - red_amount} 逐行求和）。
     * 改这一处，可开票清单 / 待开票合计 / 付款上限 / GR-IR 差额 / 台账小字全部同时按净额算 ——
     * 不要在别处各自再减一次，否则又成第二套口径。
     */
    String INVOICE_JOIN = """
            LEFT JOIN (SELECT ii.receipt_id AS receipt_id,
                              SUM(ii.invoice_amount - ii.red_amount) AS invoiced,
                              SUM(ii.red_amount) AS red,
                              COUNT(DISTINCT ii.invoice_id) AS inv_count
                       FROM pms_purchase_invoice_item ii
                       JOIN pms_purchase_invoice inv
                         ON inv.id = ii.invoice_id AND inv.deleted = 0 AND inv.status = 1
                       WHERE ii.deleted = 0
                       GROUP BY ii.receipt_id) f ON f.receipt_id = v.id
            """;

    /** 到货单骨架 + 已开票：{@code v} 到货单、{@code o} 补货单、{@code a} 应付金额、{@code p} 已付、{@code f} 已开票。 */
    String OPEN_FROM = PayableQueryMapper.RECEIPT_FROM + INVOICE_JOIN;

    /**
     * 票对（M80）：在 {@link #OPEN_FROM} 后面挂「有效发票明细 + 该票对已付」。
     *
     * <p>{@code pp} 只算有效付款单，键是 {@code (receipt_id, invoice_id)}——
     * 同一张票跨多张到货单时，各票对各算各的，不互相抵消。
     */
    String PAIR_JOIN = """
            JOIN pms_purchase_invoice_item ii ON ii.receipt_id = v.id AND ii.deleted = 0
            JOIN pms_purchase_invoice inv ON inv.id = ii.invoice_id AND inv.deleted = 0 AND inv.status = 1
            LEFT JOIN (SELECT pi.receipt_id AS receipt_id,
                              pi.invoice_id AS invoice_id,
                              SUM(pi.amount) AS paid
                       FROM pms_payment_item pi
                       JOIN pms_payment pm ON pm.id = pi.payment_id AND pm.deleted = 0 AND pm.status = 0
                       WHERE pi.deleted = 0
                       GROUP BY pi.receipt_id, pi.invoice_id) pp
                   ON pp.receipt_id = v.id AND pp.invoice_id = ii.invoice_id
            """;

    /** 票对的公共列（顺序与 {@link PaymentPairRow} 严格一致）。 */
    String PAIR_COLUMNS = """
            SELECT v.id AS receipt_id,
                   v.receipt_no AS receipt_no,
                   v.arrived_at AS arrived_at,
                   o.supplier_id AS supplier_id,
                   o.supplier_name AS supplier_name,
                   inv.id AS invoice_id,
                   inv.invoice_no AS invoice_no,
                   inv.invoice_date AS invoice_date,
                   ii.invoice_amount - ii.red_amount AS invoice_amount,
                   COALESCE(pp.paid, 0) AS pair_paid_amount,
                   a.amount AS payable_amount,
                   COALESCE(f.invoiced, 0) AS invoiced_amount,
                   COALESCE(p.paid, 0) AS receipt_paid_amount
            """;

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
     * 指定票对的原料（M80 付款登记校验用）：按发票集合 × 到货单集合取回，
     * 两个集合都为空时返回空（Service 不调）。
     */
    @Select("""
            <script>
            """ + PAIR_COLUMNS + OPEN_FROM + PAIR_JOIN + """
            WHERE o.deleted = 0
              AND ii.invoice_id IN
              <foreach collection="invoiceIds" item="id" open="(" separator="," close=")">#{id}</foreach>
              AND ii.receipt_id IN
              <foreach collection="receiptIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<PaymentPairRow> selectPaymentPairs(@Param("invoiceIds") Collection<Long> invoiceIds,
                                            @Param("receiptIds") Collection<Long> receiptIds);

    /**
     * 见票付款的选票清单（M80）：某供应商当前还能付的票对，按到货时间升序、同日按发票 id 升序。
     *
     * <p>只出「票还欠着、到货单也还欠着」的行；{@code payableNow} 不在 SQL 里算，
     * 由 Service 用同一套算式现算（避免第二份口径）。
     */
    @Select("""
            <script>
            """ + PAIR_COLUMNS + OPEN_FROM + PAIR_JOIN + """
            WHERE o.deleted = 0
              AND a.amount IS NOT NULL AND a.amount &gt; 0
              AND ii.invoice_amount - ii.red_amount - COALESCE(pp.paid, 0) &gt; 0
              AND a.amount - COALESCE(p.paid, 0) &gt; 0
              AND (inv.supplier_id IS NULL OR inv.supplier_id = o.supplier_id)
            <if test="supplierId != null">
                AND o.supplier_id = #{supplierId}
            </if>
            <if test="keyword != null and keyword != ''">
                AND (v.receipt_no LIKE CONCAT('%', #{keyword}, '%')
                     OR o.supplier_name LIKE CONCAT('%', #{keyword}, '%')
                     OR inv.invoice_no LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            ORDER BY v.arrived_at ASC, v.id ASC, inv.id ASC
            LIMIT #{limit}
            </script>
            """)
    List<PaymentPairRow> selectPaymentOptions(@Param("supplierId") Long supplierId,
                                              @Param("keyword") String keyword,
                                              @Param("limit") int limit);

    /** 发票号（M80 付款记录展示用）：一次 IN 取回，按 id 索引。 */
    @Select("""
            <script>
            SELECT id, invoice_no
            FROM pms_purchase_invoice
            WHERE deleted = 0
              AND id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<InvoiceNoRow> selectInvoiceNos(@Param("ids") Collection<Long> ids);

    /** 发票维度的已付合计（M80）：一次 IN，只算有效付款单。 */
    @Select("""
            <script>
            SELECT pi.invoice_id AS invoice_id,
                   COALESCE(SUM(pi.amount), 0) AS paid_amount
            FROM pms_payment_item pi
            JOIN pms_payment pm ON pm.id = pi.payment_id AND pm.deleted = 0 AND pm.status = 0
            WHERE pi.deleted = 0
              AND pi.invoice_id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            GROUP BY pi.invoice_id
            </script>
            """)
    List<InvoicePaidRow> selectInvoicePaid(@Param("ids") Collection<Long> ids);

    /**
     * 每张到货单「未付清的有效票数」（M80 台账发票列小字）：按票对判（票额 &gt; 该票对已付）。
     *
     * <p>一票多单时各单各判，所以这里按 {@code ii.id} 分组再按到货单计数。
     */
    @Select("""
            <script>
            SELECT t.receipt_id AS receipt_id, COUNT(*) AS unpaid_count
            FROM (SELECT ii.receipt_id AS receipt_id,
                         ii.invoice_amount - ii.red_amount AS amount,
                         COALESCE(SUM(CASE WHEN pm.id IS NOT NULL THEN pi.amount ELSE 0 END), 0) AS paid
                  FROM pms_purchase_invoice_item ii
                  JOIN pms_purchase_invoice inv
                    ON inv.id = ii.invoice_id AND inv.deleted = 0 AND inv.status = 1
                  LEFT JOIN pms_payment_item pi
                    ON pi.invoice_id = ii.invoice_id AND pi.receipt_id = ii.receipt_id AND pi.deleted = 0
                  LEFT JOIN pms_payment pm
                    ON pm.id = pi.payment_id AND pm.deleted = 0 AND pm.status = 0
                  WHERE ii.deleted = 0
                    AND ii.receipt_id IN
                    <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                  GROUP BY ii.id, ii.receipt_id, ii.invoice_amount, ii.red_amount) t
            WHERE t.paid &lt; t.amount
            GROUP BY t.receipt_id
            </script>
            """)
    List<ReceiptUnpaidInvoiceRow> selectUnpaidInvoiceCounts(@Param("ids") Collection<Long> ids);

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

    /**
     * GR/IR 差额溯源（M83）：逐到货单一行，<b>全量</b>（不分页、不聚合）。
     *
     * <p>只出原始数——应付、净开票、已红冲、有效票张数、缺价行数；未开票 / 超开票 / 状态 / 账龄
     * 全在 {@code GrIrTraceService} 里派生（口径只写一遍）。合计与供应商小计也由 Java 累加，
     * 这样「合计 = 行求和」天然成立（同 M60 纪律），不必再写第二条聚合 SQL。
     *
     * <p>列顺序与 {@link GrIrTraceRow} 严格一致（record 位置映射，别名不参与）。
     * 全拒收单（应付 0）与应付页口径一致地剔除；缺价单（{@code payable_amount} 为 null）保留，
     * 由 Service 计入「金额待补」且不参与任何金额合计。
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
                   COALESCE(f.red, 0) AS red_amount,
                   COALESCE(f.inv_count, 0) AS invoice_count,
                   a.missing AS missing_cost_rows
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
            ORDER BY v.arrived_at ASC, v.id ASC
            </script>
            """)
    List<GrIrTraceRow> selectGrIrRows(@Param("from") LocalDateTime from,
                                      @Param("to") LocalDateTime to,
                                      @Param("supplierId") Long supplierId,
                                      @Param("keyword") String keyword);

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

    /**
     * 区间内的红冲合计（M82）：只算「被冲的蓝字票仍有效」的红冲单。
     *
     * <p>作废的蓝字票不进任何额度，它的红冲也不该出现在 KPI 里（否则「已开票 − 已红冲」会双扣）。
     * 空集时 {@code SUM} 为 NULL，必须 COALESCE。
     */
    @Select("""
            SELECT COUNT(*) AS red_count,
                   COALESCE(SUM(r.amount), 0) AS red_amount,
                   COALESCE(SUM(r.tax_amount), 0) AS red_tax_amount
            FROM pms_purchase_invoice_red r
            JOIN pms_purchase_invoice inv
              ON inv.id = r.invoice_id AND inv.deleted = 0 AND inv.status = 1
            WHERE r.deleted = 0
              AND r.red_date >= #{from} AND r.red_date <= #{to}
            """)
    PurchaseRedSummaryRow selectRedSummary(@Param("from") LocalDate from, @Param("to") LocalDate to);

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
