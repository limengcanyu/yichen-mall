package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.Expense;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 费用支出（M73）。三条口径：
 *
 * <ol>
 *   <li><b>列表含已撤销行</b>：撤销只在 {@code status} 上标注，行仍要看得见（否则对不上账）；</li>
 *   <li><b>合计只算有效费用</b>：{@code status = 0}，与账户余额的「− Σ 有效费用」同一过滤；</li>
 *   <li><b>区间 {@code [from, to+1)}</b> 按 {@code expense_date}（业务日）而不是创建时间归集，
 *       与 M60 的到货时间、M71 的付款日同一思路。</li>
 * </ol>
 *
 * <p>自定义 {@code @Select} 不走 MP 逻辑删除，{@code deleted = 0} 必须在 SQL 里手写。
 */
@Mapper
public interface ExpenseMapper extends BaseMapper<Expense> {

    /** 费用列表：区间 + 科目/账户/状态筛选，按费用日期倒序（同日按 id 倒序，翻页稳定）。 */
    @Select("""
            <script>
            SELECT e.id, e.expense_no, e.category, e.amount, e.account_id, e.account_name,
                   e.expense_date, e.handler, e.status, e.void_reason, e.voided_at, e.remark
            FROM pms_expense e
            WHERE e.deleted = 0
              AND e.expense_date &gt;= #{from} AND e.expense_date &lt; #{to}
            <if test="keyword != null">
                AND (e.expense_no LIKE CONCAT('%', #{keyword}, '%')
                     OR e.handler LIKE CONCAT('%', #{keyword}, '%')
                     OR e.remark LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="category != null">
                AND e.category = #{category}
            </if>
            <if test="accountId != null">
                AND e.account_id = #{accountId}
            </if>
            <if test="status != null">
                AND e.status = #{status}
            </if>
            ORDER BY e.expense_date DESC, e.id DESC
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<ExpenseRow> selectRows(@Param("from") LocalDate from, @Param("to") LocalDate to,
                                @Param("keyword") String keyword, @Param("category") Integer category,
                                @Param("accountId") Long accountId, @Param("status") Integer status,
                                @Param("offset") long offset, @Param("limit") long limit);

    /** 列表总数：与 {@link #selectRows} 同一套过滤（计数不带排序）。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM pms_expense e
            WHERE e.deleted = 0
              AND e.expense_date &gt;= #{from} AND e.expense_date &lt; #{to}
            <if test="keyword != null">
                AND (e.expense_no LIKE CONCAT('%', #{keyword}, '%')
                     OR e.handler LIKE CONCAT('%', #{keyword}, '%')
                     OR e.remark LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="category != null">
                AND e.category = #{category}
            </if>
            <if test="accountId != null">
                AND e.account_id = #{accountId}
            </if>
            <if test="status != null">
                AND e.status = #{status}
            </if>
            </script>
            """)
    long countRows(@Param("from") LocalDate from, @Param("to") LocalDate to,
                   @Param("keyword") String keyword, @Param("category") Integer category,
                   @Param("accountId") Long accountId, @Param("status") Integer status);

    /** 区间合计：<b>不受</b>关键词/科目/账户/状态筛选影响（KPI 是全区间口径）。 */
    @Select("""
            SELECT COALESCE(SUM(CASE WHEN status = 0 THEN amount ELSE 0 END), 0) AS expense_total,
                   COALESCE(SUM(CASE WHEN status = 0 THEN 1 ELSE 0 END), 0) AS expense_count,
                   COALESCE(SUM(CASE WHEN status = 1 THEN 1 ELSE 0 END), 0) AS voided_count
            FROM pms_expense
            WHERE deleted = 0 AND expense_date >= #{from} AND expense_date < #{to}
            """)
    ExpenseTotalsRow selectTotals(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** 单个费用（详情 / 撤销前回读），列顺序与 {@link ExpenseRow} 一致。 */
    @Select("""
            SELECT e.id, e.expense_no, e.category, e.amount, e.account_id, e.account_name,
                   e.expense_date, e.handler, e.status, e.void_reason, e.voided_at, e.remark
            FROM pms_expense e
            WHERE e.deleted = 0 AND e.id = #{id}
            """)
    ExpenseRow selectRow(@Param("id") long id);

    /** 某账户有效费用合计（撤销后自然回落）；账户余额与账户详情共用。 */
    @Select("""
            SELECT COALESCE(SUM(amount), 0)
            FROM pms_expense
            WHERE deleted = 0 AND status = 0 AND account_id = #{accountId}
            """)
    BigDecimal selectExpenseOf(@Param("accountId") long accountId);

    /** 单号撞号检测：同日前缀已有多少条（撞号就顺延，不建唯一键，同 M62/M71）。 */
    @Select("""
            SELECT COUNT(*)
            FROM pms_expense
            WHERE deleted = 0 AND expense_no LIKE CONCAT(#{prefix}, '%')
            """)
    long countNoOfPrefix(@Param("prefix") String prefix);

    /** 撤销：{@code 0 → 1} 条件更新，重复撤销 0 行（上层按幂等返回当前单）。 */
    @Update("""
            UPDATE pms_expense
            SET status = 1, void_reason = #{reason}, voided_at = #{voidedAt}
            WHERE id = #{id} AND deleted = 0 AND status = 0
            """)
    int voidExpense(@Param("id") long id, @Param("reason") String reason,
                    @Param("voidedAt") LocalDateTime voidedAt);
}
