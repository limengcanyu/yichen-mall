package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.BankStatement;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.util.List;

/**
 * 银行对账单批次（M76）。四条口径：
 *
 * <ol>
 *   <li><b>列表按 {@code period_to DESC, id DESC}</b>：最近对完的期在最上面，同 M74/M75 列表；</li>
 *   <li><b>已勾行数用子查询现算</b>：不落冗余列（同 M20 累计已发件数教训）；</li>
 *   <li><b>状态流转走条件 UPDATE</b>：定稿 / 取消定稿以影响行数 1 判定成功，禁止 {@code updateById} 整行覆盖；</li>
 *   <li><b>自定义 {@code @Select} 不走 MP 逻辑删除</b>：{@code deleted = 0} 必须手写。</li>
 * </ol>
 */
@Mapper
public interface BankStatementMapper extends BaseMapper<BankStatement> {

    /** 批次列表：区间按「与本批有交集」判，状态可选；已勾行数子查询现算。 */
    @Select("""
            <script>
            SELECT s.id, s.batch_no, s.account_id, s.account_code, s.account_name,
                   s.period_from, s.period_to, s.line_count,
                   (SELECT COUNT(*) FROM pms_bank_statement_line l
                     WHERE l.statement_id = s.id AND l.deleted = 0 AND l.match_source IS NOT NULL)
                       AS matched_count,
                   s.statement_balance, s.status, s.created_by, s.created_at, s.settled_at, s.remark
            FROM pms_bank_statement s
            WHERE s.deleted = 0
            <if test="accountId != null"> AND s.account_id = #{accountId} </if>
            <if test="status != null"> AND s.status = #{status} </if>
            <if test="from != null"> AND s.period_to &gt;= #{from} </if>
            <if test="to != null"> AND s.period_from &lt;= #{to} </if>
            ORDER BY s.period_to DESC, s.id DESC
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<BankStatementRow> selectRows(@Param("accountId") Long accountId, @Param("status") Integer status,
                                      @Param("from") LocalDate from, @Param("to") LocalDate to,
                                      @Param("offset") long offset, @Param("limit") long limit);

    /** 列表总数：与 {@link #selectRows} 同一套过滤（计数不带排序）。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM pms_bank_statement s
            WHERE s.deleted = 0
            <if test="accountId != null"> AND s.account_id = #{accountId} </if>
            <if test="status != null"> AND s.status = #{status} </if>
            <if test="from != null"> AND s.period_to &gt;= #{from} </if>
            <if test="to != null"> AND s.period_from &lt;= #{to} </if>
            </script>
            """)
    long countRows(@Param("accountId") Long accountId, @Param("status") Integer status,
                   @Param("from") LocalDate from, @Param("to") LocalDate to);

    /** 某状态的批次数（KPI：全部 / 未定稿各一条）。 */
    @Select("""
            SELECT COUNT(*) FROM pms_bank_statement s
            WHERE s.deleted = 0 AND s.status = #{status}
            """)
    long countByStatus(@Param("status") int status);

    /** 全部未定稿批次的未勾行数合计（KPI「待勾对行数」）。 */
    @Select("""
            SELECT COUNT(*)
            FROM pms_bank_statement_line l
            JOIN pms_bank_statement s ON s.id = l.statement_id AND s.deleted = 0
            WHERE l.deleted = 0 AND l.match_source IS NULL AND s.status = 1
            """)
    long countPendingLines();

    /** 最近一期批次（KPI 差额用；按 period_to DESC 取一条），无批次返回 null。 */
    @Select("""
            SELECT s.id, s.batch_no, s.account_id, s.account_code, s.account_name,
                   s.period_from, s.period_to, s.line_count,
                   (SELECT COUNT(*) FROM pms_bank_statement_line l
                     WHERE l.statement_id = s.id AND l.deleted = 0 AND l.match_source IS NOT NULL)
                       AS matched_count,
                   s.statement_balance, s.status, s.created_by, s.created_at, s.settled_at, s.remark
            FROM pms_bank_statement s
            WHERE s.deleted = 0
            ORDER BY s.period_to DESC, s.id DESC
            LIMIT 1
            """)
    BankStatementRow selectLatest();

    /** 当日最大批次号（撞号顺延用）；没有返回 null。 */
    @Select("""
            SELECT MAX(s.batch_no) FROM pms_bank_statement s
            WHERE s.deleted = 0 AND s.batch_no LIKE CONCAT(#{prefix}, '%')
            """)
    String selectMaxNoOfPrefix(@Param("prefix") String prefix);

    /** 批次号是否已存在（撞号顺延判据）。 */
    @Select("""
            SELECT COUNT(*) FROM pms_bank_statement s
            WHERE s.deleted = 0 AND s.batch_no = #{batchNo}
            """)
    long countNo(@Param("batchNo") String batchNo);

    /** 定稿：对账中 → 已定稿（条件更新，0 行由上层回查判定幂等或并发）。 */
    @Update("""
            UPDATE pms_bank_statement
            SET status = 2, settled_by = #{operator}, settled_at = NOW()
            WHERE id = #{id} AND deleted = 0 AND status = 1
            """)
    int settle(@Param("id") long id, @Param("operator") String operator);

    /** 取消定稿：已定稿 → 对账中，清定稿人与时间。 */
    @Update("""
            UPDATE pms_bank_statement
            SET status = 1, settled_by = NULL, settled_at = NULL
            WHERE id = #{id} AND deleted = 0 AND status = 2
            """)
    int unsettle(@Param("id") long id);
}
