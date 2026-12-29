package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.AccountClose;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

/**
 * 资金结账批次（M75）。四条口径：
 *
 * <ol>
 *   <li><b>列表按 {@code period_to DESC, id DESC}</b>：最近结的期在最上面，同 M74 转账列表；</li>
 *   <li><b>{@code accountId} 过滤走 {@code EXISTS}</b>：批次是「一批多账户」，不看明细就不知道这批是否涉及某账户；</li>
 *   <li><b>覆盖截止日只算已结账</b>：{@code status = 1} 的 {@code MAX(period_to)}，重开的不算；</li>
 *   <li><b>自定义 {@code @Select} 不走 MP 逻辑删除</b>：{@code deleted = 0} 必须手写。</li>
 * </ol>
 */
@Mapper
public interface AccountCloseMapper extends BaseMapper<AccountClose> {

    /** 批次列表：区间按「与 [from, to] 有交集」判，账户用 EXISTS，状态可选。 */
    @Select("""
            <script>
            SELECT c.id, c.close_no, c.period_from, c.period_to, c.scope, c.account_count, c.status,
                   c.created_by, c.created_at, c.reopened_by, c.reopened_at, c.reopen_reason, c.remark
            FROM pms_account_close c
            WHERE c.deleted = 0
            <if test="from != null"> AND c.period_to &gt;= #{from} </if>
            <if test="to != null"> AND c.period_from &lt;= #{to} </if>
            <if test="accountId != null">
                AND EXISTS (SELECT 1 FROM pms_account_close_item i
                            WHERE i.close_id = c.id AND i.deleted = 0 AND i.account_id = #{accountId})
            </if>
            <if test="status != null"> AND c.status = #{status} </if>
            ORDER BY c.period_to DESC, c.id DESC
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<AccountCloseRow> selectRows(@Param("from") LocalDate from, @Param("to") LocalDate to,
                                     @Param("accountId") Long accountId, @Param("status") Integer status,
                                     @Param("offset") long offset, @Param("limit") long limit);

    /** 列表总数：与 {@link #selectRows} 同一套过滤（计数不带排序）。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM pms_account_close c
            WHERE c.deleted = 0
            <if test="from != null"> AND c.period_to &gt;= #{from} </if>
            <if test="to != null"> AND c.period_from &lt;= #{to} </if>
            <if test="accountId != null">
                AND EXISTS (SELECT 1 FROM pms_account_close_item i
                            WHERE i.close_id = c.id AND i.deleted = 0 AND i.account_id = #{accountId})
            </if>
            <if test="status != null"> AND c.status = #{status} </if>
            </script>
            """)
    long countRows(@Param("from") LocalDate from, @Param("to") LocalDate to,
                   @Param("accountId") Long accountId, @Param("status") Integer status);

    /** 已结账覆盖的最远日期（没有返回 null）：KPI「已结账至」与页面提示共用。 */
    @Select("""
            SELECT MAX(c.period_to) FROM pms_account_close c
            WHERE c.deleted = 0 AND c.status = 1
            """)
    LocalDate selectClosedUntil();

    /** 某状态的批次数（KPI：已结账 / 已重开各一条）。 */
    @Select("""
            SELECT COUNT(*) FROM pms_account_close c
            WHERE c.deleted = 0 AND c.status = #{status}
            """)
    long countByStatus(@Param("status") int status);

    /** 最近一期已结账批次（KPI 差异、详情默认打开）：按 period_to DESC 取一条。 */
    @Select("""
            SELECT c.id, c.close_no, c.period_from, c.period_to, c.scope, c.account_count, c.status,
                   c.created_by, c.created_at, c.reopened_by, c.reopened_at, c.reopen_reason, c.remark
            FROM pms_account_close c
            WHERE c.deleted = 0 AND c.status = 1
            ORDER BY c.period_to DESC, c.id DESC
            LIMIT 1
            """)
    AccountCloseRow selectLatestClosed();

    /** 单号占用检查：撞号顺延（不建带 deleted 的唯一键，同 M62/M71/M74）。 */
    @Select("""
            SELECT COUNT(*) FROM pms_account_close c
            WHERE c.close_no = #{closeNo}
            """)
    long countNo(@Param("closeNo") String closeNo);
}
