package com.yichen.mall.replenish.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 预付账款的<b>只读查询</b>（M84，写路径见 {@link PrepaymentMapper}）。
 *
 * <p>五条口径：
 *
 * <ol>
 *   <li><b>余额现算</b>：{@code amount − used_amount}，不落列（落了就会出现「改金额忘改余额」）；</li>
 *   <li><b>有效 = status IN (1, 2, 4)（M85 把「已退回」也算进金额口径）</b>：已用完的单金额贡献仍是 {@code amount}（它本来就没余额了），
 *       只有作废（3）不计；</li>
 *   <li><b>今天不进 SQL</b>：到期/区间一律由调用方传 {@code from}/{@code to}（左闭右开），
 *       与 M71 应付台账同一做法，口径不受数据库时区影响、可单测；</li>
 *   <li><b>租户条件由拦截器追加</b>，这里不写 tenant；</li>
 *   <li>自定义 {@code @Select} 不走 MP 逻辑删除，{@code deleted = 0} 手写。</li>
 * </ol>
 */
@Mapper
public interface PrepaymentQueryMapper {

    /** 列表 / 计数共用的 FROM + WHERE（改口径只改这一段）。 */
    String LIST_FROM = """
            FROM pms_prepayment p
            WHERE p.deleted = 0
            <if test="supplierId != null">
                AND p.supplier_id = #{supplierId}
            </if>
            <if test="status != null">
                AND p.status = #{status}
            </if>
            <if test="from != null">
                AND p.pay_date &gt;= #{from}
            </if>
            <if test="to != null">
                AND p.pay_date &lt; #{to}
            </if>
            <if test="keyword != null">
                AND (p.prepay_no LIKE CONCAT('%', #{keyword}, '%')
                     OR p.supplier_name LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            """;

    /** 列表：业务日期倒序，同日按 ID 倒序（翻页稳定）。 */
    @Select("<script>SELECT p.id, p.prepay_no, p.supplier_id, p.supplier_name, p.amount, p.used_amount,"
            + " p.refunded_amount, p.pay_date, p.account_id, p.account_name, p.method, p.status,"
            + " p.voided_at, p.void_reason, p.remark, p.created_by, p.created_at,"
            + " (SELECT COUNT(*) FROM pms_prepayment_apply ap"
            + "   WHERE ap.prepayment_id = p.id AND ap.deleted = 0) AS apply_count,"
            + " (SELECT COUNT(*) FROM pms_prepayment_refund rf"
            + "   WHERE rf.prepayment_id = p.id AND rf.deleted = 0) AS refund_count"
            + " " + LIST_FROM
            + " ORDER BY p.pay_date DESC, p.id DESC LIMIT #{offset}, #{limit}</script>")
    List<PrepaymentRow> selectList(@Param("supplierId") Long supplierId,
                                   @Param("status") Integer status,
                                   @Param("from") LocalDate from,
                                   @Param("to") LocalDate to,
                                   @Param("keyword") String keyword,
                                   @Param("offset") long offset, @Param("limit") long limit);

    /** 列表条数（与 {@link #selectList} 同一 FROM/WHERE）。 */
    @Select("<script>SELECT COUNT(*) " + LIST_FROM + "</script>")
    long countList(@Param("supplierId") Long supplierId,
                   @Param("status") Integer status,
                   @Param("from") LocalDate from,
                   @Param("to") LocalDate to,
                   @Param("keyword") String keyword);

    /** 导出用：同列表口径但不分页（服务层限 20000 行）。 */
    @Select("<script>SELECT p.id, p.prepay_no, p.supplier_id, p.supplier_name, p.amount, p.used_amount,"
            + " p.refunded_amount, p.pay_date, p.account_id, p.account_name, p.method, p.status,"
            + " p.voided_at, p.void_reason, p.remark, p.created_by, p.created_at,"
            + " (SELECT COUNT(*) FROM pms_prepayment_apply ap"
            + "   WHERE ap.prepayment_id = p.id AND ap.deleted = 0) AS apply_count,"
            + " (SELECT COUNT(*) FROM pms_prepayment_refund rf"
            + "   WHERE rf.prepayment_id = p.id AND rf.deleted = 0) AS refund_count"
            + " " + LIST_FROM
            + " ORDER BY p.pay_date DESC, p.id DESC LIMIT #{limit}</script>")
    List<PrepaymentRow> selectForExport(@Param("supplierId") Long supplierId,
                                       @Param("status") Integer status,
                                       @Param("from") LocalDate from,
                                       @Param("to") LocalDate to,
                                       @Param("keyword") String keyword,
                                       @Param("limit") long limit);

    /** 单头（详情 / 作废后回显）。 */
    @Select("""
            SELECT p.id, p.prepay_no, p.supplier_id, p.supplier_name, p.amount, p.used_amount,
                   p.refunded_amount, p.pay_date, p.account_id, p.account_name, p.method, p.status,
                   p.voided_at, p.void_reason, p.remark, p.created_by, p.created_at,
                   (SELECT COUNT(*) FROM pms_prepayment_apply ap
                     WHERE ap.prepayment_id = p.id AND ap.deleted = 0) AS apply_count,
                   (SELECT COUNT(*) FROM pms_prepayment_refund rf
                     WHERE rf.prepayment_id = p.id AND rf.deleted = 0) AS refund_count
            FROM pms_prepayment p
            WHERE p.deleted = 0 AND p.id = #{id}
            """)
    PrepaymentRow selectOne(@Param("id") long id);

    /**
     * 供应商级汇总：只算有效（1/2），按余额倒序。
     *
     * <p>没有有效预付的供应商不出现（不是「余额 0 的一堆行」）；
     * 合计由服务层对返回行累加（不写第二条 SQL，保证「合计 = 行求和」）。
     */
    @Select("""
            SELECT p.supplier_id AS supplier_id, MAX(p.supplier_name) AS supplier_name,
                   SUM(p.amount) AS total_amount, SUM(p.used_amount) AS used_amount,
                   SUM(p.refunded_amount) AS refunded_amount,
                   SUM(p.amount - p.used_amount - p.refunded_amount) AS balance,
                   COUNT(*) AS active_count, MAX(p.pay_date) AS last_pay_date
            FROM pms_prepayment p
            WHERE p.deleted = 0 AND p.status IN (1, 2, 4)
            GROUP BY p.supplier_id
            ORDER BY balance DESC, p.supplier_id ASC
            """)
    List<PrepaymentSummaryRow> selectSummary();

    /** 全店有效预付的合计（五数 KPI 用；空集由 COALESCE 兜住，v0.69.1 的坑）。 */
    @Select("""
            SELECT COALESCE(SUM(amount), 0) AS total_amount,
                   COALESCE(SUM(used_amount), 0) AS used_amount,
                   COALESCE(SUM(refunded_amount), 0) AS refunded_amount,
                   COALESCE(SUM(amount - used_amount - refunded_amount), 0) AS balance,
                   COUNT(*) AS active_count
            FROM pms_prepayment
            WHERE deleted = 0 AND status IN (1, 2, 4)
            """)
    PrepaymentTotalsRow selectTotals();

    /** 本月新增：按 {@code pay_date} 落在当月（含今天），作废单不计。 */
    @Select("""
            SELECT COALESCE(SUM(amount), 0)
            FROM pms_prepayment
            WHERE deleted = 0 AND status IN (1, 2, 4) AND pay_date >= #{from} AND pay_date < #{to}
            """)
    BigDecimal selectAmountBetween(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** 某供应商下仍有余额的预付单（付款抽屉选项），老的先用。 */
    @Select("""
            SELECT p.id, p.prepay_no, p.supplier_id, p.supplier_name, p.amount, p.used_amount,
                   p.refunded_amount, p.pay_date, p.account_id, p.account_name, p.method, p.status,
                   p.voided_at, p.void_reason, p.remark, p.created_by, p.created_at,
                   0 AS apply_count, 0 AS refund_count
            FROM pms_prepayment p
            WHERE p.deleted = 0 AND p.status IN (1, 2, 4)
              AND p.used_amount + p.refunded_amount < p.amount
              AND p.supplier_id = #{supplierId}
            ORDER BY p.pay_date ASC, p.id ASC
            LIMIT #{limit}
            """)
    List<PrepaymentRow> selectOptions(@Param("supplierId") long supplierId, @Param("limit") long limit);

    /** 冲抵明细（详情用）：顺着付款单取状态，撤销的行也列出来并标注。 */
    @Select("""
            SELECT ap.id, ap.payment_id, ap.payment_no, ap.amount, ap.applied_at,
                   pm.status AS payment_status, pm.voided_at AS payment_voided_at
            FROM pms_prepayment_apply ap
            LEFT JOIN pms_payment pm ON pm.id = ap.payment_id AND pm.deleted = 0
            WHERE ap.deleted = 0 AND ap.prepayment_id = #{prepaymentId}
            ORDER BY ap.applied_at DESC, ap.id DESC
            """)
    List<PrepaymentApplyRow> selectApplies(@Param("prepaymentId") long prepaymentId);

    /**
     * 退回记录（M85，详情用）：撤销的也列出来并带原因（{@code status = 1}）。
     *
     * <p>按业务日期倒序、同日按 id 倒序——与预付列表同一翻页口径。
     */
    @Select("""
            SELECT rf.id, rf.refund_no, rf.prepayment_id, rf.prepay_no, rf.supplier_id,
                   rf.supplier_name, rf.amount, rf.refund_date, rf.account_id, rf.account_name,
                   rf.method, rf.status, rf.voided_at, rf.void_reason, rf.remark,
                   rf.created_by, rf.created_at
            FROM pms_prepayment_refund rf
            WHERE rf.deleted = 0 AND rf.prepayment_id = #{prepaymentId}
            ORDER BY rf.refund_date DESC, rf.id DESC
            """)
    List<PrepaymentRefundRow> selectRefunds(@Param("prepaymentId") long prepaymentId);

    /** 单条退回记录（撤销后回显、登记退回后返回）。 */
    @Select("""
            SELECT rf.id, rf.refund_no, rf.prepayment_id, rf.prepay_no, rf.supplier_id,
                   rf.supplier_name, rf.amount, rf.refund_date, rf.account_id, rf.account_name,
                   rf.method, rf.status, rf.voided_at, rf.void_reason, rf.remark,
                   rf.created_by, rf.created_at
            FROM pms_prepayment_refund rf
            WHERE rf.deleted = 0 AND rf.id = #{id}
            """)
    PrepaymentRefundRow selectRefund(@Param("id") long id);
}
