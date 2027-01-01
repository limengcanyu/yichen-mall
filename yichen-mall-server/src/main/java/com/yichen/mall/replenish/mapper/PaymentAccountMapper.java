package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.PaymentAccount;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 付款账户（M72）、资金日记账（M73）、账户间转账（M74）与预付/预付款退回（M84/M85）。五条口径：
 *
 * <ol>
 *   <li><b>余额不落列，M85 起是八来源</b>：
 *       {@code opening_balance + Σ回款净额 − Σ有效付款(amount − prepaid_amount) − Σ有效费用
 *       − Σ有效预付 + Σ有效转入 − Σ有效转出 + Σ有效预付退回}，
 *       八处聚合各自 {@code COALESCE(..., 0)}（空集返 NULL 会炸基本类型，v0.69.1 的坑）；</li>
 *   <li><b>预付只扣一次</b>（M84）：登记预付时扣账户余额，付款用预付冲抵时<b>不再扣</b>
 *       （付款派生表按 {@code amount − prepaid_amount} 算），所以 {@code prepaid_amount} 默认 0
 *       让 M84 之前的所有付款单口径一分不差；退回归还时只在<b>第八来源</b>加回，不改预付那一支；</li>
 *   <li><b>回款净额</b>：{@code GREATEST(pay_record.amount − oms_order.refunded_amount, 0)}，只算
 *       {@code status = 1} 的成功支付单、按 {@code pay_time} 归集——<b>退款不单独生成流水行</b>，
 *       跨日退款会回溯历史日记账期末（设计 §五 的已知取舍）；</li>
 *   <li><b>转账两边同源</b>：转入 / 转出两个派生表都从 {@code pms_cash_transfer} 取、只算
 *       {@code status = 0}，所以全店 {@code Σ转入 = Σ转出}，<b>搬钱不改「余额合计」</b>；</li>
 *   <li><b>未归户的款项不进任何账户</b>：付款看 {@code pms_payment.account_id}，回款看
 *       {@code oms_pay_record.account_id}，派生表都过滤 {@code IS NOT NULL}；</li>
 *   <li><b>流水含已撤销行</b>：撤销只在 {@code status} 上标注，行仍要看得见（否则对不上账）。</li>
 * </ol>
 *
 * <p>自定义 {@code @Select} 不走 MP 逻辑删除，{@code deleted = 0} 必须在 SQL 里手写。
 * <b>八来源的列表达式与七张派生表都写成类常量</b>：列表 / 详情 / KPI 共用同一份，
 * 避免 M72 那种「同一口径抄两遍」的漂移（改一处忘另一处就会一半页面余额不对）。
 */
@Mapper
public interface PaymentAccountMapper extends BaseMapper<PaymentAccount> {

    /**
     * 有效付款派生表（M71，M84 起改<b>现金口径</b>）：只算 {@code status = 0}，撤销后自然回落；
     * 金额是 {@code amount − prepaid_amount}——用预付冲抵的部分钱早在预付时出过账，
     * 这里再扣一次就是把同一笔钱扣两遍。
     */
    String PAID_JOIN = """
            LEFT JOIN (
                SELECT account_id, SUM(amount - prepaid_amount) AS paid, COUNT(*) AS cnt
                FROM pms_payment
                WHERE status = 0 AND account_id IS NOT NULL AND deleted = 0
                GROUP BY account_id
            ) p ON p.account_id = a.id
            """;

    /**
     * 有效预付派生表（M84，第七来源）：{@code status IN (1, 2, 4)} 的预付单全额都是已出账的钱，
     * 作废（3）不计——作废等于退款回来，余额自然回升；<b>「4 已退回」必须计入</b>，
     * 否则全退之后 {@link #REFUND_JOIN} 仍加回整笔，余额会凭空多出一份（M85 实测 5200 vs 4200）。
     *
     * <p>注意它减的是<b>预付总额</b>而不是余额：钱在登记那一刻就付完了，冲抵只平移挂账。
     */
    String PREPAID_JOIN = """
            LEFT JOIN (
                SELECT account_id, SUM(amount) AS prepaid, COUNT(*) AS cnt
                FROM pms_prepayment
                WHERE status IN (1, 2, 4) AND account_id IS NOT NULL AND deleted = 0
                GROUP BY account_id
            ) pp ON pp.account_id = a.id
            """;

    /**
     * 有效预付退回派生表（M85，第八来源）：{@code status = 0} 的退回单金额<b>加回</b>余额，
     * 撤销（1）不计——撤销等于这笔钱没退回来。
     *
     * <p>它加的是<b>退回总额</b>而不是预付单的余额：退回只把已经出去的钱收回来一部分，
     * 与 {@link #PREPAID_JOIN} 的「全额出去」正好互补，两者都按各自单据自身的 status 过滤。
     */
    String REFUND_JOIN = """
            LEFT JOIN (
                SELECT account_id, SUM(amount) AS refunded, COUNT(*) AS cnt
                FROM pms_prepayment_refund
                WHERE status = 0 AND account_id IS NOT NULL AND deleted = 0
                GROUP BY account_id
            ) rf ON rf.account_id = a.id
            """;

    /**
     * 回款净额派生表（M73）：成功支付单减去订单已退金额，负数收敛为 0。
     * <b>退款不进流水行</b>，只在净额里抵扣（跨日退款会回溯历史日记账期末）。
     */
    String RECEIVED_JOIN = """
            LEFT JOIN (
                SELECT r.account_id AS account_id,
                       SUM(GREATEST(r.amount - COALESCE(o.refunded_amount, 0), 0)) AS received,
                       COUNT(*) AS cnt
                FROM oms_pay_record r
                LEFT JOIN oms_order o ON o.id = r.order_id AND o.deleted = 0
                WHERE r.status = 1 AND r.account_id IS NOT NULL AND r.deleted = 0
                GROUP BY r.account_id
            ) r ON r.account_id = a.id
            """;

    /** 有效费用派生表（M73）：{@code status = 0}，撤销后自然回落。 */
    String EXPENSE_JOIN = """
            LEFT JOIN (
                SELECT account_id, SUM(amount) AS spent, COUNT(*) AS cnt
                FROM pms_expense
                WHERE status = 0 AND deleted = 0
                GROUP BY account_id
            ) x ON x.account_id = a.id
            """;

    /** 有效转入派生表（M74）：只算 {@code status = 0}，撤销后自然回落。 */
    String TRANSFER_IN_JOIN = """
            LEFT JOIN (
                SELECT to_account_id AS account_id, SUM(amount) AS transferred_in, COUNT(*) AS cnt
                FROM pms_cash_transfer
                WHERE status = 0 AND deleted = 0
                GROUP BY to_account_id
            ) ti ON ti.account_id = a.id
            """;

    /**
     * 有效转出派生表（M74）：与 {@link #TRANSFER_IN_JOIN} 是同一批单的两侧，
     * 所以全店 {@code Σ转入 = Σ转出}——搬钱不改「余额合计」，这是 M74 的核心不变量。
     */
    String TRANSFER_OUT_JOIN = """
            LEFT JOIN (
                SELECT from_account_id AS account_id, SUM(amount) AS transferred_out, COUNT(*) AS cnt
                FROM pms_cash_transfer
                WHERE status = 0 AND deleted = 0
                GROUP BY from_account_id
            ) tfo ON tfo.account_id = a.id
            """;

    /** 账户行公共列（含八来源余额）。列顺序必须与 {@link PaymentAccountRow} 一致。 */
    String ACCOUNT_COLUMNS = """
            a.id, a.code, a.name, a.type, a.bank_name, a.account_no, a.channel_code,
            a.opening_balance, a.opening_date, a.status, a.sort_no, a.remark,
            COALESCE(p.paid, 0) AS paid_amount, COALESCE(p.cnt, 0) AS payment_count,
            COALESCE(r.received, 0) AS received_amount, COALESCE(x.spent, 0) AS expense_amount,
            COALESCE(ti.transferred_in, 0) AS transfer_in_amount,
            COALESCE(tfo.transferred_out, 0) AS transfer_out_amount,
            COALESCE(pp.prepaid, 0) AS prepaid_amount,
            COALESCE(rf.refunded, 0) AS refunded_amount,
            a.opening_balance + COALESCE(r.received, 0) - COALESCE(p.paid, 0) - COALESCE(x.spent, 0)
                + COALESCE(ti.transferred_in, 0) - COALESCE(tfo.transferred_out, 0)
                - COALESCE(pp.prepaid, 0) + COALESCE(rf.refunded, 0) AS balance
            """;

    /** 账户列表：每条带已付/已收/费用合计与四来源现算余额（一次聚合，不给每行再查一次）。 */
    @Select("<script>SELECT " + ACCOUNT_COLUMNS
            + " FROM pms_payment_account a " + PAID_JOIN + PREPAID_JOIN + RECEIVED_JOIN + EXPENSE_JOIN
            + TRANSFER_IN_JOIN
            + TRANSFER_OUT_JOIN
            + REFUND_JOIN
            + """
            WHERE a.deleted = 0
            <if test="keyword != null">
                AND (a.code LIKE CONCAT('%', #{keyword}, '%') OR a.name LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="status != null">
                AND a.status = #{status}
            </if>
            ORDER BY a.sort_no, a.id
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<PaymentAccountRow> selectRows(@Param("keyword") String keyword, @Param("status") Integer status,
                                       @Param("offset") long offset, @Param("limit") long limit);

    /** 列表总数：与 {@link #selectRows} 同一套过滤条件（计数不带排序）。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM pms_payment_account a
            WHERE a.deleted = 0
            <if test="keyword != null">
                AND (a.code LIKE CONCAT('%', #{keyword}, '%') OR a.name LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="status != null">
                AND a.status = #{status}
            </if>
            </script>
            """)
    long countRows(@Param("keyword") String keyword, @Param("status") Integer status);

    /** 单个账户（列表同款聚合），详情、日记账与「余额校验」共用。 */
    @Select("SELECT " + ACCOUNT_COLUMNS
            + " FROM pms_payment_account a " + PAID_JOIN + PREPAID_JOIN + RECEIVED_JOIN + EXPENSE_JOIN
            + TRANSFER_IN_JOIN
            + TRANSFER_OUT_JOIN
            + REFUND_JOIN
            + " WHERE a.deleted = 0 AND a.id = #{id}")
    PaymentAccountRow selectRow(@Param("id") long id);

    /**
     * 全店 KPI：账户数 / 启用数 / 余额合计 / 账户已付 / 全店已付 / 账户已收 / 全店已收 / 账户费用。
     *
     * <p>「未归户」是两个差量：付款看 {@code shopPaidTotal − paidTotal}，
     * 回款看 {@code shopReceivedTotal − receivedTotal}。
     */
    @Select("SELECT COUNT(*) AS account_count,"
            + " SUM(CASE WHEN a.status = 1 THEN 1 ELSE 0 END) AS enabled_count,"
            + " COALESCE(SUM(a.opening_balance + COALESCE(r.received, 0) - COALESCE(p.paid, 0)"
            + "          - COALESCE(x.spent, 0) + COALESCE(ti.transferred_in, 0)"
            + "          - COALESCE(tfo.transferred_out, 0) - COALESCE(pp.prepaid, 0)"
            + "          + COALESCE(rf.refunded, 0)), 0) AS balance_total,"
            + " COALESCE(SUM(COALESCE(p.paid, 0)), 0) AS paid_total,"
            + " (SELECT COALESCE(SUM(s.amount - s.prepaid_amount), 0) FROM pms_payment s"
            + "  WHERE s.deleted = 0 AND s.status = 0) AS shop_paid_total,"
            + " COALESCE(SUM(COALESCE(r.received, 0)), 0) AS received_total,"
            + " COALESCE(SUM(COALESCE(x.spent, 0)), 0) AS expense_total,"
            + " (SELECT COALESCE(SUM(GREATEST(pr.amount - COALESCE(od.refunded_amount, 0), 0)), 0)"
            + "  FROM oms_pay_record pr LEFT JOIN oms_order od ON od.id = pr.order_id AND od.deleted = 0"
            + "  WHERE pr.deleted = 0 AND pr.status = 1) AS shop_received_total"
            + " FROM pms_payment_account a " + PAID_JOIN + PREPAID_JOIN + RECEIVED_JOIN + EXPENSE_JOIN
            + TRANSFER_IN_JOIN
            + TRANSFER_OUT_JOIN
            + REFUND_JOIN
            + " WHERE a.deleted = 0")
    PaymentAccountTotalsRow selectTotals();

    /**
     * 区间流出：窗口内有效付款的<b>现金支出</b>合计（{@code [from, to)} 左闭右开，与 M60 窗口同口径）。
     *
     * <p>M84 起按 {@code amount − prepaid_amount}：用预付冲抵的部分钱在预付登记的时点已经出过账，
     * 结账区间里不能再算一次流出（否则结账期末与账户余额对不上）。
     */
    @Select("""
            SELECT COALESCE(SUM(amount - prepaid_amount), 0)
            FROM pms_payment
            WHERE deleted = 0 AND status = 0 AND paid_at >= #{from} AND paid_at < #{to}
            """)
    BigDecimal selectWindowPaid(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 区间流入：窗口内回款净额（含未归户的成功支付单，与全店口径一致）。 */
    @Select("""
            SELECT COALESCE(SUM(GREATEST(r.amount - COALESCE(o.refunded_amount, 0), 0)), 0)
            FROM oms_pay_record r
            LEFT JOIN oms_order o ON o.id = r.order_id AND o.deleted = 0
            WHERE r.deleted = 0 AND r.status = 1 AND r.pay_time >= #{from} AND r.pay_time < #{to}
            """)
    BigDecimal selectWindowReceived(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 区间退回：窗口内有效预付退回合计（按 {@code refund_date} 业务日归集，是<b>流入</b>）。 */
    @Select("""
            SELECT COALESCE(SUM(amount), 0)
            FROM pms_prepayment_refund
            WHERE deleted = 0 AND status = 0 AND refund_date >= #{from} AND refund_date < #{to}
            """)
    BigDecimal selectWindowRefunded(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** 区间费用：窗口内有效费用合计（按 {@code expense_date} 业务日归集）。 */
    @Select("""
            SELECT COALESCE(SUM(amount), 0)
            FROM pms_expense
            WHERE deleted = 0 AND status = 0 AND expense_date >= #{from} AND expense_date < #{to}
            """)
    BigDecimal selectWindowExpense(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** 区间转入：窗口内有效转入合计（按 {@code transfer_date} 业务日归集）。 */
    @Select("""
            SELECT COALESCE(SUM(amount), 0)
            FROM pms_cash_transfer
            WHERE deleted = 0 AND status = 0 AND transfer_date >= #{from} AND transfer_date < #{to}
            """)
    BigDecimal selectWindowTransferIn(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** 区间转出：窗口内有效转出合计（与 {@link #selectWindowTransferIn} 恒等，搬钱不改全店金额）。 */
    @Select("""
            SELECT COALESCE(SUM(amount), 0)
            FROM pms_cash_transfer
            WHERE deleted = 0 AND status = 0 AND transfer_date >= #{from} AND transfer_date < #{to}
            """)
    BigDecimal selectWindowTransferOut(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** 某账户当前已付合计（只算有效付款单，M84 起是现金口径 {@code amount − prepaid_amount}）。 */
    @Select("""
            SELECT COALESCE(SUM(amount - prepaid_amount), 0)
            FROM pms_payment
            WHERE deleted = 0 AND status = 0 AND account_id = #{accountId}
            """)
    BigDecimal selectPaidOf(@Param("accountId") long accountId);

    /** 某账户当前回款净额（只算成功支付单，已退金额抵扣）。 */
    @Select("""
            SELECT COALESCE(SUM(GREATEST(r.amount - COALESCE(o.refunded_amount, 0), 0)), 0)
            FROM oms_pay_record r
            LEFT JOIN oms_order o ON o.id = r.order_id AND o.deleted = 0
            WHERE r.deleted = 0 AND r.status = 1 AND r.account_id = #{accountId}
            """)
    BigDecimal selectReceivedOf(@Param("accountId") long accountId);

    /**
     * 账户流水（M73 起三来源合并）：回款 / 采购付款 / 费用，按发生时间倒序。
     *
     * <p>{@code method} 是「来源内的分类码」：付款 = 付款方式（1 银行 / 2 现金 / 3 其它）、
     * 费用 = 科目（1 房租 … 9 其它）、回款 = null（渠道在 {@code channel} 列）。
     * 三支都以 {@code ref_no} 为单号、{@code occurred_at} 为业务时间。
     */
    @Select("<script>SELECT * FROM (" + AccountFlowRow.UNION_SQL
            + """
            ) t
            WHERE t.occurred_at >= #{from} AND t.occurred_at &lt; #{to}
            <if test="source != null">
                AND t.source = #{source}
            </if>
            ORDER BY t.occurred_at DESC, t.source ASC, t.ref_id DESC
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<AccountFlowRow> selectFlows(@Param("accountId") long accountId,
                                     @Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                     @Param("source") Integer source,
                                     @Param("offset") long offset, @Param("limit") long limit);

    /** 流水条数（与 {@link #selectFlows} 同一区间与来源过滤）。 */
    @Select("<script>SELECT COUNT(*) FROM (" + AccountFlowRow.UNION_SQL
            + """
            ) t
            WHERE t.occurred_at >= #{from} AND t.occurred_at &lt; #{to}
            <if test="source != null">
                AND t.source = #{source}
            </if>
            </script>
            """)
    long countFlows(@Param("accountId") long accountId,
                    @Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                    @Param("source") Integer source);

    /**
     * 资金日记账：按日聚合六来源的流入/流出（{@code [from, to)} 左闭右开）。
     *
     * <p>只返回<b>有发生额的日子</b>，没流水的日期由服务层补空行（区间不能因为没动账就断档）。
     */
    @Select("""
            SELECT t.d AS day,
                   COALESCE(SUM(t.inflow), 0) AS inflow,
                   COALESCE(SUM(t.outflow), 0) AS outflow
            FROM (
                SELECT DATE(r.pay_time) AS d,
                       GREATEST(r.amount - COALESCE(o.refunded_amount, 0), 0) AS inflow,
                       0 AS outflow
                FROM oms_pay_record r
                LEFT JOIN oms_order o ON o.id = r.order_id AND o.deleted = 0
                WHERE r.deleted = 0 AND r.status = 1 AND r.account_id = #{accountId}
                UNION ALL
                SELECT DATE(pm.paid_at) AS d, 0 AS inflow, pm.amount - pm.prepaid_amount AS outflow
                FROM pms_payment pm
                WHERE pm.deleted = 0 AND pm.status = 0 AND pm.account_id = #{accountId}
                UNION ALL
                SELECT pp.pay_date AS d, 0 AS inflow, pp.amount AS outflow
                FROM pms_prepayment pp
                WHERE pp.deleted = 0 AND pp.status IN (1, 2, 4) AND pp.account_id = #{accountId}
                UNION ALL
                SELECT ex.expense_date AS d, 0 AS inflow, ex.amount AS outflow
                FROM pms_expense ex
                WHERE ex.deleted = 0 AND ex.status = 0 AND ex.account_id = #{accountId}
                UNION ALL
                SELECT rf.refund_date AS d, rf.amount AS inflow, 0 AS outflow
                FROM pms_prepayment_refund rf
                WHERE rf.deleted = 0 AND rf.status = 0 AND rf.account_id = #{accountId}
                UNION ALL
                SELECT tr.transfer_date AS d, tr.amount AS inflow, 0 AS outflow
                FROM pms_cash_transfer tr
                WHERE tr.deleted = 0 AND tr.status = 0 AND tr.to_account_id = #{accountId}
                UNION ALL
                SELECT tr.transfer_date AS d, 0 AS inflow, tr.amount AS outflow
                FROM pms_cash_transfer tr
                WHERE tr.deleted = 0 AND tr.status = 0 AND tr.from_account_id = #{accountId}
            ) t
            WHERE t.d >= #{from} AND t.d < #{to}
            GROUP BY t.d
            ORDER BY t.d
            """)
    List<JournalDayRow> selectDailyFlows(@Param("accountId") long accountId,
                                         @Param("from") LocalDate from, @Param("to") LocalDate to);

    /**
     * 区间分项小计（M75 结账快照用）：七支与 {@link #selectDailyFlows} 同一批数据、同一窗口
     * （{@code [from, to)} 左闭右开），只是按来源分组而不是按日分组。
     *
     * <p>只返回有发生额的来源，空来源由服务层补 0；<b>不允许在结账服务里另写一份</b>
     * ——两份口径漂移就是「结账期末与日记账期末对不上」（同 M72 的教训）。
     */
    @Select("""
            SELECT s.source, SUM(s.amount) AS amount
            FROM (
                SELECT 1 AS source, GREATEST(r.amount - COALESCE(o.refunded_amount, 0), 0) AS amount
                FROM oms_pay_record r
                LEFT JOIN oms_order o ON o.id = r.order_id AND o.deleted = 0
                WHERE r.deleted = 0 AND r.status = 1 AND r.account_id = #{accountId}
                  AND r.pay_time >= #{from} AND r.pay_time < #{to}
                UNION ALL
                SELECT 2 AS source, pm.amount - pm.prepaid_amount AS amount
                FROM pms_payment pm
                WHERE pm.deleted = 0 AND pm.status = 0 AND pm.account_id = #{accountId}
                  AND pm.paid_at >= #{from} AND pm.paid_at < #{to}
                UNION ALL
                SELECT 3 AS source, ex.amount AS amount
                FROM pms_expense ex
                WHERE ex.deleted = 0 AND ex.status = 0 AND ex.account_id = #{accountId}
                  AND ex.expense_date >= #{fromDate} AND ex.expense_date < #{toDate}
                UNION ALL
                SELECT 6 AS source, pp.amount AS amount
                FROM pms_prepayment pp
                WHERE pp.deleted = 0 AND pp.status IN (1, 2, 4) AND pp.account_id = #{accountId}
                  AND pp.pay_date >= #{fromDate} AND pp.pay_date < #{toDate}
                UNION ALL
                SELECT 7 AS source, rf.amount AS amount
                FROM pms_prepayment_refund rf
                WHERE rf.deleted = 0 AND rf.status = 0 AND rf.account_id = #{accountId}
                  AND rf.refund_date >= #{fromDate} AND rf.refund_date < #{toDate}
                UNION ALL
                SELECT 4 AS source, tr.amount AS amount
                FROM pms_cash_transfer tr
                WHERE tr.deleted = 0 AND tr.status = 0 AND tr.to_account_id = #{accountId}
                  AND tr.transfer_date >= #{fromDate} AND tr.transfer_date < #{toDate}
                UNION ALL
                SELECT 5 AS source, tr.amount AS amount
                FROM pms_cash_transfer tr
                WHERE tr.deleted = 0 AND tr.status = 0 AND tr.from_account_id = #{accountId}
                  AND tr.transfer_date >= #{fromDate} AND tr.transfer_date < #{toDate}
            ) s
            GROUP BY s.source
            """)
    List<RangeBreakdownRow> selectRangeBreakdown(@Param("accountId") long accountId,
                                                 @Param("from") LocalDateTime from,
                                                 @Param("to") LocalDateTime to,
                                                 @Param("fromDate") LocalDate fromDate,
                                                 @Param("toDate") LocalDate toDate);

    /** 编码回写（先插后回写，0 行由上层回查兜底）；条件里带 {@code code IS NULL} 保证只回填一次。 */
    @Update("""
            UPDATE pms_payment_account SET code = #{code}
            WHERE id = #{id} AND deleted = 0 AND code IS NULL
            """)
    int backfillCode(@Param("id") long id, @Param("code") String code);

    /** 按渠道找绑定账户（回款归户用）：渠道唯一，返回 {@code id + name}，没绑返回 null。 */
    @Select("""
            SELECT a.id AS account_id, a.name AS account_name
            FROM pms_payment_account a
            WHERE a.deleted = 0 AND a.status = 1 AND a.channel_code = #{channelCode}
            ORDER BY a.sort_no, a.id
            LIMIT 1
            """)
    AccountChannelRow selectByChannel(@Param("channelCode") String channelCode);

    /** 渠道占用检查：同一渠道是否已被别的账户绑（{@code excludeId} 为编辑时的自身）。 */
    @Select("""
            SELECT COUNT(*)
            FROM pms_payment_account a
            WHERE a.deleted = 0 AND a.channel_code = #{channelCode}
              AND (#{excludeId} IS NULL OR a.id <> #{excludeId})
            """)
    long countByChannel(@Param("channelCode") String channelCode, @Param("excludeId") Long excludeId);
}
