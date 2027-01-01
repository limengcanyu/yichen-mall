package com.yichen.mall.refundanalysis.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 售后退款归因的只读查询（M87）。
 *
 * <p><b>零 UPDATE、零建表零加列</b>：所有数字从 {@code oms_refund}（单头金额与原因快照）、
 * {@code oms_refund_item}（SKU 与件数）、{@code oms_refund_reason}（原因名）、{@code pms_sku} /
 * {@code pms_spu} / {@code pms_supplier}（编码、商品名、主供应商名）现算。唯一 DDL 是
 * {@code V63} 的 {@code idx_refund_item_sku}。
 *
 * <p>租户条件一律由 {@code TenantLineInnerInterceptor} 追加（M43 R1），<b>这里不写 tenant 条件</b>
 * ——它同时改写 JOIN 的每一张表与派生表/子查询（M43 用 general log 实测）。
 *
 * <p>四条口径在这层落地，改必须连第 61 套 e2e 一起改：
 * <ol>
 *   <li><b>时间锚点 = {@code COALESCE(apply_time, created_at)}</b>（申请时间），不是 {@code refund_time}。
 *       看板/结算按「钱什么时候退出去」归集，本视图按「问题什么时候被提出」归集，两者天然不等。</li>
 *   <li><b>计入状态由 {@code statuses} 参数传入</b>：{@code RefundAnalysisService.STATUSES}
 *       是唯一一份（0/1/4/5/6/7/8），SQL 里<b>不许再手写一遍</b>，否则两处口径迟早分叉。</li>
 *   <li><b>金额两套口径</b>：单头 {@code r.amount} 是实退金额（换货恒 0）；明细
 *       {@code SUM(CASE WHEN refund_type = 3 THEN 0 ELSE i.amount END)} 是商品金额。实测两者不等
 *       （换货单明细有单价×件数快照、走优惠的退款单单头被收敛），<b>不许互相折算</b>。</li>
 *   <li><b>「未分类」= 空码或字典失效，且在 SQL 层就归一</b>：{@code reason_code IS NULL/''} 或
 *       {@code LEFT JOIN} 字典后 {@code rr.name IS NULL}（字典行被逻辑删除、或被改过 code，
 *       现网实测有 {@code E2E_RENAME_* } 这类悬空码）。分组一律用
 *       {@code CASE WHEN rr.name IS NULL THEN NULL ELSE r.reason_code END}，<b>不许只在 Java 侧转空串</b>
 *       ——那样空码与多个悬空码会变成多行「未分类」，与 {@code unclassifiedCount} 对不上。
 *       用 {@code rr.name} 而不用 {@code rr.code} 判定，是因为 name 是 NOT NULL 列、命中与否不会误判。</li>
 * </ol>
 *
 * <p>空集兜底（M68）：映射到基本类型的 {@code SUM(...)} / {@code SUM(CASE ...)} 一律带
 * {@code COALESCE(..., 0)}；本类把结果装进包装类型的 record，由 service 兜成 {@code 0.00}。
 */
public interface RefundAnalysisQueryMapper {

    /** 单头聚合：笔数、件数、换货件数、实退金额、未分类笔数。 */
    @Select("""
            <script>
            SELECT COUNT(*) AS refund_count,
                   COALESCE(SUM(r.quantity_total), 0) AS refund_qty,
                   COALESCE(SUM(CASE WHEN r.refund_type = 3 THEN r.quantity_total ELSE 0 END), 0) AS exchange_qty,
                   SUM(r.amount) AS refund_amount,
                   COALESCE(SUM(CASE WHEN r.reason_code IS NULL OR r.reason_code = ''
                                           OR rr.code IS NULL THEN 1 ELSE 0 END), 0) AS unclassified_count
            FROM oms_refund r
            LEFT JOIN oms_refund_reason rr ON rr.code = r.reason_code AND rr.deleted = 0
            WHERE r.deleted = 0
              AND r.status IN
              <foreach collection="statuses" item="st" open="(" separator="," close=")">#{st}</foreach>
              AND COALESCE(r.apply_time, r.created_at) &gt;= #{from}
              AND COALESCE(r.apply_time, r.created_at) &lt; #{to}
            <if test="type != null">AND r.refund_type = #{type}</if>
            <if test="unclassified">AND (r.reason_code IS NULL OR r.reason_code = '' OR rr.code IS NULL)</if>
            <if test="reasonCode != null">AND r.reason_code = #{reasonCode}</if>
            </script>
            """)
    RefundAnalysisRows.SummaryRow summaryOf(@Param("from") LocalDateTime from,
                                           @Param("to") LocalDateTime to,
                                           @Param("statuses") List<Integer> statuses,
                                           @Param("type") Integer type,
                                           @Param("reasonCode") String reasonCode,
                                           @Param("unclassified") boolean unclassified);

    /** 明细级聚合：涉及 SKU 数与商品金额（{@code skuAmount} 口径，换货 0）。 */
    @Select("""
            <script>
            SELECT COUNT(DISTINCT i.sku_id) AS sku_count,
                   SUM(CASE WHEN r.refund_type = 3 THEN 0 ELSE i.amount END) AS sku_amount
            FROM oms_refund_item i
            JOIN oms_refund r ON r.id = i.refund_id
            LEFT JOIN oms_refund_reason rr ON rr.code = r.reason_code AND rr.deleted = 0
            WHERE i.deleted = 0 AND r.deleted = 0
              AND r.status IN
              <foreach collection="statuses" item="st" open="(" separator="," close=")">#{st}</foreach>
              AND COALESCE(r.apply_time, r.created_at) &gt;= #{from}
              AND COALESCE(r.apply_time, r.created_at) &lt; #{to}
            <if test="type != null">AND r.refund_type = #{type}</if>
            <if test="unclassified">AND (r.reason_code IS NULL OR r.reason_code = '' OR rr.code IS NULL)</if>
            <if test="reasonCode != null">AND r.reason_code = #{reasonCode}</if>
            </script>
            """)
    RefundAnalysisRows.ItemAggRow itemAggOf(@Param("from") LocalDateTime from,
                                            @Param("to") LocalDateTime to,
                                            @Param("statuses") List<Integer> statuses,
                                            @Param("type") Integer type,
                                            @Param("reasonCode") String reasonCode,
                                            @Param("unclassified") boolean unclassified);

    /**
     * 按原因分组（单头级）。
     *
     * <p>必须建在单头表上：一笔售后单只有一个原因码，若建在明细表上会按明细行重复计数，
     * 而单头金额又不能按行拆分（拆出来就是第二套金额）。
     */
    @Select("""
            <script>
            SELECT CASE WHEN rr.name IS NULL THEN NULL ELSE r.reason_code END AS code,
                   rr.name AS name,
                   rr.sort_no AS sort_no,
                   COUNT(*) AS refund_count,
                   COALESCE(SUM(r.quantity_total), 0) AS qty,
                   SUM(r.amount) AS amount
            FROM oms_refund r
            LEFT JOIN oms_refund_reason rr ON rr.code = r.reason_code AND rr.deleted = 0
            WHERE r.deleted = 0
              AND r.status IN
              <foreach collection="statuses" item="st" open="(" separator="," close=")">#{st}</foreach>
              AND COALESCE(r.apply_time, r.created_at) &gt;= #{from}
              AND COALESCE(r.apply_time, r.created_at) &lt; #{to}
            <if test="type != null">AND r.refund_type = #{type}</if>
            <if test="unclassified">AND (r.reason_code IS NULL OR r.reason_code = '' OR rr.code IS NULL)</if>
            <if test="reasonCode != null">AND r.reason_code = #{reasonCode}</if>
            GROUP BY CASE WHEN rr.name IS NULL THEN NULL ELSE r.reason_code END, rr.name, rr.sort_no
            </script>
            """)
    List<RefundAnalysisRows.ReasonRow> reasonsOf(@Param("from") LocalDateTime from,
                                                 @Param("to") LocalDateTime to,
                                                 @Param("statuses") List<Integer> statuses,
                                                 @Param("type") Integer type,
                                                 @Param("reasonCode") String reasonCode,
                                                 @Param("unclassified") boolean unclassified);

    /** 原因 → 涉及 SKU 数（明细级），与 {@link #reasonsOf} 在 service 里按 code 合并。 */
    @Select("""
            <script>
            SELECT CASE WHEN rr.name IS NULL THEN NULL ELSE r.reason_code END AS code,
                   COUNT(DISTINCT i.sku_id) AS sku_count
            FROM oms_refund_item i
            JOIN oms_refund r ON r.id = i.refund_id
            LEFT JOIN oms_refund_reason rr ON rr.code = r.reason_code AND rr.deleted = 0
            WHERE i.deleted = 0 AND r.deleted = 0
              AND r.status IN
              <foreach collection="statuses" item="st" open="(" separator="," close=")">#{st}</foreach>
              AND COALESCE(r.apply_time, r.created_at) &gt;= #{from}
              AND COALESCE(r.apply_time, r.created_at) &lt; #{to}
            <if test="type != null">AND r.refund_type = #{type}</if>
            <if test="unclassified">AND (r.reason_code IS NULL OR r.reason_code = '' OR rr.code IS NULL)</if>
            <if test="reasonCode != null">AND r.reason_code = #{reasonCode}</if>
            GROUP BY CASE WHEN rr.name IS NULL THEN NULL ELSE r.reason_code END
            </script>
            """)
    List<RefundAnalysisRows.ReasonSkuRow> reasonSkuCountsOf(@Param("from") LocalDateTime from,
                                                            @Param("to") LocalDateTime to,
                                                            @Param("statuses") List<Integer> statuses,
                                                            @Param("type") Integer type,
                                                            @Param("reasonCode") String reasonCode,
                                                            @Param("unclassified") boolean unclassified);

    /**
     * SKU 排行。
     *
     * <p>排序 {@code qty desc → amount desc → sku_id asc}：<b>件数是跨 1/2/3 型唯一可比指标</b>
     * （换货金额恒 0，只按金额排会把「尺码不合适换货」全沉底），第三键保证翻页稳定。
     */
    @Select("""
            <script>
            SELECT i.sku_id AS sku_id,
                   MAX(s.sku_no) AS sku_no,
                   COALESCE(MAX(s.name), MAX(i.sku_name)) AS sku_name,
                   MAX(p.name) AS spu_name,
                   MAX(s.supplier_id) AS supplier_id,
                   MAX(sup.name) AS supplier_name,
                   COALESCE(SUM(i.quantity), 0) AS qty,
                   SUM(CASE WHEN r.refund_type = 3 THEN 0 ELSE i.amount END) AS amount,
                   COUNT(DISTINCT r.id) AS refund_count,
                   MAX(COALESCE(r.apply_time, r.created_at)) AS last_apply_time
            FROM oms_refund_item i
            JOIN oms_refund r ON r.id = i.refund_id
            LEFT JOIN oms_refund_reason rr ON rr.code = r.reason_code AND rr.deleted = 0
            LEFT JOIN pms_sku s ON s.id = i.sku_id AND s.deleted = 0
            LEFT JOIN pms_spu p ON p.id = i.spu_id AND p.deleted = 0
            LEFT JOIN pms_supplier sup ON sup.id = s.supplier_id AND sup.deleted = 0
            WHERE i.deleted = 0 AND r.deleted = 0
              AND r.status IN
              <foreach collection="statuses" item="st" open="(" separator="," close=")">#{st}</foreach>
              AND COALESCE(r.apply_time, r.created_at) &gt;= #{from}
              AND COALESCE(r.apply_time, r.created_at) &lt; #{to}
            <if test="type != null">AND r.refund_type = #{type}</if>
            <if test="unclassified">AND (r.reason_code IS NULL OR r.reason_code = '' OR rr.code IS NULL)</if>
            <if test="reasonCode != null">AND r.reason_code = #{reasonCode}</if>
            <if test="keyword != null and keyword != ''">
                AND (s.sku_no LIKE CONCAT('%', #{keyword}, '%')
                     OR s.name LIKE CONCAT('%', #{keyword}, '%')
                     OR p.name LIKE CONCAT('%', #{keyword}, '%')
                     OR i.sku_name LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            GROUP BY i.sku_id
            ORDER BY qty DESC, amount DESC, i.sku_id ASC
            LIMIT #{limit}
            </script>
            """)
    List<RefundAnalysisRows.SkuRow> skuRowsOf(@Param("from") LocalDateTime from,
                                              @Param("to") LocalDateTime to,
                                              @Param("statuses") List<Integer> statuses,
                                              @Param("type") Integer type,
                                              @Param("reasonCode") String reasonCode,
                                              @Param("unclassified") boolean unclassified,
                                              @Param("keyword") String keyword,
                                              @Param("limit") int limit);

    /** SKU 分组总数（{@code truncated} 判据与页面 total）。 */
    @Select("""
            <script>
            SELECT COUNT(*) FROM (
                SELECT i.sku_id
                FROM oms_refund_item i
                JOIN oms_refund r ON r.id = i.refund_id
                LEFT JOIN oms_refund_reason rr ON rr.code = r.reason_code AND rr.deleted = 0
                LEFT JOIN pms_sku s ON s.id = i.sku_id AND s.deleted = 0
                LEFT JOIN pms_spu p ON p.id = i.spu_id AND p.deleted = 0
                WHERE i.deleted = 0 AND r.deleted = 0
                  AND r.status IN
                  <foreach collection="statuses" item="st" open="(" separator="," close=")">#{st}</foreach>
                  AND COALESCE(r.apply_time, r.created_at) &gt;= #{from}
                  AND COALESCE(r.apply_time, r.created_at) &lt; #{to}
                <if test="type != null">AND r.refund_type = #{type}</if>
                <if test="unclassified">AND (r.reason_code IS NULL OR r.reason_code = '' OR rr.code IS NULL)</if>
                <if test="reasonCode != null">AND r.reason_code = #{reasonCode}</if>
                <if test="keyword != null and keyword != ''">
                    AND (s.sku_no LIKE CONCAT('%', #{keyword}, '%')
                         OR s.name LIKE CONCAT('%', #{keyword}, '%')
                         OR p.name LIKE CONCAT('%', #{keyword}, '%')
                         OR i.sku_name LIKE CONCAT('%', #{keyword}, '%'))
                </if>
                GROUP BY i.sku_id
            ) t
            </script>
            """)
    long skuTotalOf(@Param("from") LocalDateTime from,
                    @Param("to") LocalDateTime to,
                    @Param("statuses") List<Integer> statuses,
                    @Param("type") Integer type,
                    @Param("reasonCode") String reasonCode,
                    @Param("unclassified") boolean unclassified,
                    @Param("keyword") String keyword);

    /** 分页后这批 SKU 的「原因 × 件数」，service 内存里取件数最多者为最常见原因。 */
    @Select("""
            <script>
            SELECT i.sku_id AS sku_id,
                   CASE WHEN rr.name IS NULL THEN NULL ELSE r.reason_code END AS code,
                   rr.name AS name,
                   rr.sort_no AS sort_no,
                   COALESCE(SUM(i.quantity), 0) AS qty
            FROM oms_refund_item i
            JOIN oms_refund r ON r.id = i.refund_id
            LEFT JOIN oms_refund_reason rr ON rr.code = r.reason_code AND rr.deleted = 0
            WHERE i.deleted = 0 AND r.deleted = 0
              AND r.status IN
              <foreach collection="statuses" item="st" open="(" separator="," close=")">#{st}</foreach>
              AND COALESCE(r.apply_time, r.created_at) &gt;= #{from}
              AND COALESCE(r.apply_time, r.created_at) &lt; #{to}
              AND i.sku_id IN
              <foreach collection="skuIds" item="sid" open="(" separator="," close=")">#{sid}</foreach>
            <if test="type != null">AND r.refund_type = #{type}</if>
            <if test="unclassified">AND (r.reason_code IS NULL OR r.reason_code = '' OR rr.code IS NULL)</if>
            <if test="reasonCode != null">AND r.reason_code = #{reasonCode}</if>
            GROUP BY i.sku_id, CASE WHEN rr.name IS NULL THEN NULL ELSE r.reason_code END,
                     rr.name, rr.sort_no
            </script>
            """)
    List<RefundAnalysisRows.SkuReasonRow> skuReasonsOf(@Param("from") LocalDateTime from,
                                                       @Param("to") LocalDateTime to,
                                                       @Param("statuses") List<Integer> statuses,
                                                       @Param("type") Integer type,
                                                       @Param("reasonCode") String reasonCode,
                                                       @Param("unclassified") boolean unclassified,
                                                       @Param("skuIds") List<Long> skuIds);

    /** 导出行：原因 × SKU 组合（金额用 {@code skuAmount} 口径）。 */
    @Select("""
            <script>
            SELECT CASE WHEN rr.name IS NULL THEN NULL ELSE r.reason_code END AS code,
                   rr.name AS name,
                   i.sku_id AS sku_id,
                   MAX(s.sku_no) AS sku_no,
                   MAX(s.name) AS sku_name,
                   MAX(p.name) AS spu_name,
                   MAX(s.supplier_id) AS supplier_id,
                   MAX(sup.name) AS supplier_name,
                   COALESCE(SUM(i.quantity), 0) AS qty,
                   SUM(CASE WHEN r.refund_type = 3 THEN 0 ELSE i.amount END) AS amount,
                   COUNT(DISTINCT r.id) AS refund_count
            FROM oms_refund_item i
            JOIN oms_refund r ON r.id = i.refund_id
            LEFT JOIN oms_refund_reason rr ON rr.code = r.reason_code AND rr.deleted = 0
            LEFT JOIN pms_sku s ON s.id = i.sku_id AND s.deleted = 0
            LEFT JOIN pms_spu p ON p.id = i.spu_id AND p.deleted = 0
            LEFT JOIN pms_supplier sup ON sup.id = s.supplier_id AND sup.deleted = 0
            WHERE i.deleted = 0 AND r.deleted = 0
              AND r.status IN
              <foreach collection="statuses" item="st" open="(" separator="," close=")">#{st}</foreach>
              AND COALESCE(r.apply_time, r.created_at) &gt;= #{from}
              AND COALESCE(r.apply_time, r.created_at) &lt; #{to}
            <if test="type != null">AND r.refund_type = #{type}</if>
            <if test="unclassified">AND (r.reason_code IS NULL OR r.reason_code = '' OR rr.code IS NULL)</if>
            <if test="reasonCode != null">AND r.reason_code = #{reasonCode}</if>
            GROUP BY CASE WHEN rr.name IS NULL THEN NULL ELSE r.reason_code END, rr.name, i.sku_id
            ORDER BY qty DESC, amount DESC, i.sku_id ASC
            </script>
            """)
    List<RefundAnalysisRows.ExportRow> exportRowsOf(@Param("from") LocalDateTime from,
                                                    @Param("to") LocalDateTime to,
                                                    @Param("statuses") List<Integer> statuses,
                                                    @Param("type") Integer type,
                                                    @Param("reasonCode") String reasonCode,
                                                    @Param("unclassified") boolean unclassified);

    /** 导出总行数（护栏，导出前先查）。 */
    @Select("""
            <script>
            SELECT COUNT(*) FROM (
                SELECT 1
                FROM oms_refund_item i
                JOIN oms_refund r ON r.id = i.refund_id
                LEFT JOIN oms_refund_reason rr ON rr.code = r.reason_code AND rr.deleted = 0
                WHERE i.deleted = 0 AND r.deleted = 0
                  AND r.status IN
                  <foreach collection="statuses" item="st" open="(" separator="," close=")">#{st}</foreach>
                  AND COALESCE(r.apply_time, r.created_at) &gt;= #{from}
                  AND COALESCE(r.apply_time, r.created_at) &lt; #{to}
                <if test="type != null">AND r.refund_type = #{type}</if>
                <if test="unclassified">AND (r.reason_code IS NULL OR r.reason_code = '' OR rr.code IS NULL)</if>
                <if test="reasonCode != null">AND r.reason_code = #{reasonCode}</if>
                GROUP BY CASE WHEN rr.name IS NULL THEN NULL ELSE r.reason_code END, rr.name, i.sku_id
            ) t
            </script>
            """)
    long exportRowsCount(@Param("from") LocalDateTime from,
                         @Param("to") LocalDateTime to,
                         @Param("statuses") List<Integer> statuses,
                         @Param("type") Integer type,
                         @Param("reasonCode") String reasonCode,
                         @Param("unclassified") boolean unclassified);
}
