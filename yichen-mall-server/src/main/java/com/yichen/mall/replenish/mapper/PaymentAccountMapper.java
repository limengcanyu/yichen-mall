package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.PaymentAccount;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 付款账户（M72）。三条口径：
 *
 * <ol>
 *   <li><b>余额不落列</b>：{@code a.opening_balance − COALESCE(p.paid, 0)}，{@code p} 只算 {@code status = 0}，
 *       撤销后金额自动回加；</li>
 *   <li><b>未指定账户的付款不进任何账户</b>：派生表过滤 {@code account_id IS NOT NULL}；</li>
 *   <li><b>流水含已撤销行</b>：撤销只在 {@code status} 上标注，行仍要看得见（否则对不上账）。</li>
 * </ol>
 *
 * <p>自定义 {@code @Select} 不走 MP 逻辑删除，{@code deleted = 0} 必须在 SQL 里手写。
 */
@Mapper
public interface PaymentAccountMapper extends BaseMapper<PaymentAccount> {

    /** 账户列表：每条带已付合计、付款笔数与现算余额（一次聚合，不给每行再查一次）。 */
    @Select("""
            <script>
            SELECT a.id, a.code, a.name, a.type, a.bank_name, a.account_no, a.opening_balance,
                   a.opening_date, a.status, a.sort_no, a.remark,
                   COALESCE(p.paid, 0) AS paid_amount, COALESCE(p.cnt, 0) AS payment_count,
                   a.opening_balance - COALESCE(p.paid, 0) AS balance
            FROM pms_payment_account a
            LEFT JOIN (
                SELECT account_id, SUM(amount) AS paid, COUNT(*) AS cnt
                FROM pms_payment
                WHERE status = 0 AND account_id IS NOT NULL AND deleted = 0
                GROUP BY account_id
            ) p ON p.account_id = a.id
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

    /** 单个账户（列表同款聚合），详情与「余额校验」共用。 */
    @Select("""
            SELECT a.id, a.code, a.name, a.type, a.bank_name, a.account_no, a.opening_balance,
                   a.opening_date, a.status, a.sort_no, a.remark,
                   COALESCE(p.paid, 0) AS paid_amount, COALESCE(p.cnt, 0) AS payment_count,
                   a.opening_balance - COALESCE(p.paid, 0) AS balance
            FROM pms_payment_account a
            LEFT JOIN (
                SELECT account_id, SUM(amount) AS paid, COUNT(*) AS cnt
                FROM pms_payment
                WHERE status = 0 AND account_id IS NOT NULL AND deleted = 0
                GROUP BY account_id
            ) p ON p.account_id = a.id
            WHERE a.deleted = 0 AND a.id = #{id}
            """)
    PaymentAccountRow selectRow(@Param("id") long id);

    /** 全店 KPI：账户数 / 启用数 / 余额合计 / 已付合计（不受关键词与状态筛选影响）。 */
    @Select("""
            SELECT COUNT(*) AS account_count,
                   SUM(CASE WHEN a.status = 1 THEN 1 ELSE 0 END) AS enabled_count,
                   COALESCE(SUM(a.opening_balance - COALESCE(p.paid, 0)), 0) AS balance_total,
                   COALESCE(SUM(COALESCE(p.paid, 0)), 0) AS paid_total,
                   (SELECT COALESCE(SUM(s.amount), 0) FROM pms_payment s
                    WHERE s.deleted = 0 AND s.status = 0) AS shop_paid_total
            FROM pms_payment_account a
            LEFT JOIN (
                SELECT account_id, SUM(amount) AS paid
                FROM pms_payment
                WHERE status = 0 AND account_id IS NOT NULL AND deleted = 0
                GROUP BY account_id
            ) p ON p.account_id = a.id
            WHERE a.deleted = 0
            """)
    PaymentAccountTotalsRow selectTotals();

    /** 区间流出：窗口内有效付款合计（{@code [from, to)} 左闭右开，与 M60 窗口同口径）。 */
    @Select("""
            SELECT COALESCE(SUM(amount), 0)
            FROM pms_payment
            WHERE deleted = 0 AND status = 0 AND paid_at >= #{from} AND paid_at < #{to}
            """)
    BigDecimal selectWindowPaid(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 某账户当前已付合计（只算有效付款单）；撤销后自然回落。 */
    @Select("""
            SELECT COALESCE(SUM(amount), 0)
            FROM pms_payment
            WHERE deleted = 0 AND status = 0 AND account_id = #{accountId}
            """)
    BigDecimal selectPaidOf(@Param("accountId") long accountId);

    /** 账户流水：付款单粒度、含已撤销、按付款时间倒序。 */
    @Select("""
            SELECT p.id AS payment_id, p.payment_no, p.paid_at, p.amount, p.supplier_id, p.supplier_name,
                   p.method, p.status, p.voided_at, p.void_reason, p.remark,
                   (SELECT COUNT(*) FROM pms_payment_item i
                    WHERE i.payment_id = p.id AND i.deleted = 0) AS item_count
            FROM pms_payment p
            WHERE p.deleted = 0 AND p.account_id = #{accountId}
              AND p.paid_at >= #{from} AND p.paid_at < #{to}
            ORDER BY p.paid_at DESC, p.id DESC
            LIMIT #{offset}, #{limit}
            """)
    List<AccountFlowRow> selectFlows(@Param("accountId") long accountId,
                                     @Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                     @Param("offset") long offset, @Param("limit") long limit);

    /** 流水条数（与 {@link #selectFlows} 同一区间）。 */
    @Select("""
            SELECT COUNT(*)
            FROM pms_payment p
            WHERE p.deleted = 0 AND p.account_id = #{accountId}
              AND p.paid_at >= #{from} AND p.paid_at < #{to}
            """)
    long countFlows(@Param("accountId") long accountId,
                    @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 编码回写（先插后回写，0 行由上层回查兜底）；条件里带 {@code code IS NULL} 保证只回填一次。 */
    @Update("""
            UPDATE pms_payment_account SET code = #{code}
            WHERE id = #{id} AND deleted = 0 AND code IS NULL
            """)
    int backfillCode(@Param("id") long id, @Param("code") String code);
}
