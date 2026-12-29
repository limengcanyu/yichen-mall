package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.CashTransfer;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 账户间转账（M74）。三条口径：
 *
 * <ol>
 *   <li><b>列表含已撤销行</b>：撤销只在 {@code status} 上标注，行仍要看得见（否则对不上账）；</li>
 *   <li><b>区间 {@code [from, to+1)}</b> 按 {@code transfer_date}（业务日）归集，与 M71 付款日、
 *       M73 费用日同一思路；</li>
 *   <li><b>合计只算有效单</b>：{@code status = 0}，与账户余额里「± Σ 有效转入/转出」同一过滤。</li>
 * </ol>
 *
 * <p>自定义 {@code @Select} 不走 MP 逻辑删除，{@code deleted = 0} 必须在 SQL 里手写。
 */
@Mapper
public interface CashTransferMapper extends BaseMapper<CashTransfer> {

    /** 转账列表：区间 + 关键词（单号/经办人/备注/两账户名）+ 转出/转入账户 + 状态，按日期倒序。 */
    @Select("""
            <script>
            SELECT t.id, t.transfer_no, t.from_account_id, t.from_account_name,
                   t.to_account_id, t.to_account_name, t.amount, t.transfer_date,
                   t.handler, t.status, t.void_reason, t.voided_at, t.remark
            FROM pms_cash_transfer t
            WHERE t.deleted = 0
              AND t.transfer_date &gt;= #{from} AND t.transfer_date &lt; #{to}
            <if test="keyword != null">
                AND (t.transfer_no LIKE CONCAT('%', #{keyword}, '%')
                     OR t.handler LIKE CONCAT('%', #{keyword}, '%')
                     OR t.remark LIKE CONCAT('%', #{keyword}, '%')
                     OR t.from_account_name LIKE CONCAT('%', #{keyword}, '%')
                     OR t.to_account_name LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="fromAccountId != null">
                AND t.from_account_id = #{fromAccountId}
            </if>
            <if test="toAccountId != null">
                AND t.to_account_id = #{toAccountId}
            </if>
            <if test="status != null">
                AND t.status = #{status}
            </if>
            ORDER BY t.transfer_date DESC, t.id DESC
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<CashTransferRow> selectRows(@Param("from") LocalDate from, @Param("to") LocalDate to,
                                     @Param("keyword") String keyword,
                                     @Param("fromAccountId") Long fromAccountId,
                                     @Param("toAccountId") Long toAccountId,
                                     @Param("status") Integer status,
                                     @Param("offset") long offset, @Param("limit") long limit);

    /** 列表总数：与 {@link #selectRows} 同一套过滤（计数不带排序）。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM pms_cash_transfer t
            WHERE t.deleted = 0
              AND t.transfer_date &gt;= #{from} AND t.transfer_date &lt; #{to}
            <if test="keyword != null">
                AND (t.transfer_no LIKE CONCAT('%', #{keyword}, '%')
                     OR t.handler LIKE CONCAT('%', #{keyword}, '%')
                     OR t.remark LIKE CONCAT('%', #{keyword}, '%')
                     OR t.from_account_name LIKE CONCAT('%', #{keyword}, '%')
                     OR t.to_account_name LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="fromAccountId != null">
                AND t.from_account_id = #{fromAccountId}
            </if>
            <if test="toAccountId != null">
                AND t.to_account_id = #{toAccountId}
            </if>
            <if test="status != null">
                AND t.status = #{status}
            </if>
            </script>
            """)
    long countRows(@Param("from") LocalDate from, @Param("to") LocalDate to,
                   @Param("keyword") String keyword,
                   @Param("fromAccountId") Long fromAccountId,
                   @Param("toAccountId") Long toAccountId,
                   @Param("status") Integer status);

    /**
     * 区间合计：<b>不受</b>关键词/账户/状态筛选影响（KPI 是区间全店口径）。
     *
     * <p>转出与转入是同一批有效单的两侧，两个 SUM 必然相等 —— 搬钱不改全店金额。
     */
    @Select("""
            SELECT COALESCE(SUM(CASE WHEN status = 0 THEN amount ELSE 0 END), 0) AS turned_out,
                   COALESCE(SUM(CASE WHEN status = 0 THEN amount ELSE 0 END), 0) AS turned_in,
                   COALESCE(SUM(CASE WHEN status = 0 THEN 1 ELSE 0 END), 0) AS transfer_count,
                   COALESCE(SUM(CASE WHEN status = 1 THEN 1 ELSE 0 END), 0) AS voided_count
            FROM pms_cash_transfer
            WHERE deleted = 0 AND transfer_date >= #{from} AND transfer_date < #{to}
            """)
    CashTransferTotalsRow selectTotals(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** 单张转账（详情 / 撤销后回读），列顺序与 {@link CashTransferRow} 一致。 */
    @Select("""
            SELECT t.id, t.transfer_no, t.from_account_id, t.from_account_name,
                   t.to_account_id, t.to_account_name, t.amount, t.transfer_date,
                   t.handler, t.status, t.void_reason, t.voided_at, t.remark
            FROM pms_cash_transfer t
            WHERE t.deleted = 0 AND t.id = #{id}
            """)
    CashTransferRow selectRow(@Param("id") long id);

    /** 单号撞号检测：同日前缀已有多少条（撞号就顺延，不建唯一键，同 M62/M71/M73）。 */
    @Select("""
            SELECT COUNT(*)
            FROM pms_cash_transfer
            WHERE deleted = 0 AND transfer_no LIKE CONCAT(#{prefix}, '%')
            """)
    long countNoOfPrefix(@Param("prefix") String prefix);

    /** 撤销：{@code 0 → 1} 条件更新，重复撤销 0 行（上层按幂等返回当前单）。 */
    @Update("""
            UPDATE pms_cash_transfer
            SET status = 1, void_reason = #{reason}, voided_at = #{voidedAt}
            WHERE id = #{id} AND deleted = 0 AND status = 0
            """)
    int voidTransfer(@Param("id") long id, @Param("reason") String reason,
                     @Param("voidedAt") LocalDateTime voidedAt);
}
