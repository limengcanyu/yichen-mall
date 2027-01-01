package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.AccountCloseItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

/**
 * 结账快照明细（M75）。四条口径：
 *
 * <ol>
 *   <li><b>只有已结账批次参与锁定与差异</b>：{@code pms_account_close.status = 1}，
 *       重开的批次保留明细但不锁、不再作为日记账锚点；</li>
 *   <li><b>锁定按日判定</b>：{@code period_from <= date AND period_to >= date}，两端都含；</li>
 *   <li><b>{@code account_code} 走 LEFT JOIN</b>：账户删除后历史单仍能打开（code 为空串由 CSV 层处理）；</li>
 *   <li><b>自定义 {@code @Select} 不走 MP 逻辑删除</b>：两张表的 {@code deleted = 0} 都要手写。</li>
 * </ol>
 */
@Mapper
public interface AccountCloseItemMapper extends BaseMapper<AccountCloseItem> {

    /** 批次明细（导出与详情共用）：账户编码来自主数据，账户被删则为 null。 */
    @Select("""
            SELECT i.id, i.account_id, a.code AS account_code, i.account_name,
                   i.opening_balance, i.inflow, i.outflow, i.closing_balance,
                   i.paid_amount, i.received_amount, i.expense_amount,
                   i.transfer_in, i.transfer_out, i.prepaid_amount, i.prepaid_refund_amount,
                   i.day_count
            FROM pms_account_close_item i
            LEFT JOIN pms_payment_account a ON a.id = i.account_id AND a.deleted = 0
            WHERE i.close_id = #{closeId} AND i.deleted = 0
            ORDER BY a.sort_no, i.account_id
            """)
    List<AccountCloseItemRow> selectItems(@Param("closeId") long closeId);

    /**
     * 某账户的全部已结账区间（按 {@code period_to} 升序）：日记账用它打 {@code closed} 标记、
     * 算「已结账至」与区间末日的差异。
     */
    @Select("""
            SELECT c.close_no, c.period_from, c.period_to, i.closing_balance
            FROM pms_account_close_item i
            JOIN pms_account_close c ON c.id = i.close_id AND c.deleted = 0
            WHERE i.deleted = 0 AND c.status = 1 AND i.account_id = #{accountId}
            ORDER BY c.period_to, c.id
            """)
    List<ClosedPeriodRow> selectClosedPeriods(@Param("accountId") long accountId);

    /** 锁定判定：该账户在该日期是否落在某条已结账区间内（取最近一期给文案）。 */
    @Select("""
            SELECT c.close_no, c.period_from, c.period_to
            FROM pms_account_close_item i
            JOIN pms_account_close c ON c.id = i.close_id AND c.deleted = 0
            WHERE i.deleted = 0 AND c.status = 1 AND i.account_id = #{accountId}
              AND c.period_from <= #{date} AND c.period_to >= #{date}
            ORDER BY c.period_to DESC, c.id DESC
            LIMIT 1
            """)
    LockHitRow selectLockHit(@Param("accountId") long accountId, @Param("date") LocalDate date);

    /** 全店各账户的已结账截止日（账户列表一次查出，不给每行多查一次）。 */
    @Select("""
            SELECT i.account_id AS account_id, MAX(c.period_to) AS closed_until
            FROM pms_account_close_item i
            JOIN pms_account_close c ON c.id = i.close_id AND c.deleted = 0
            WHERE i.deleted = 0 AND c.status = 1
            GROUP BY i.account_id
            """)
    List<AccountClosedUntilRow> selectClosedUntilByAccount();

    /**
     * 区间重叠预检：该账户是否已有某条已结账区间与 {@code [from, to]} 相交。
     * 同一账户同一日期不能被两批覆盖，靠这条查询 + 事务保证（不建唯一键，约束对象是范围）。
     */
    @Select("""
            SELECT c.close_no, c.period_from, c.period_to, i.closing_balance
            FROM pms_account_close_item i
            JOIN pms_account_close c ON c.id = i.close_id AND c.deleted = 0
            WHERE i.deleted = 0 AND c.status = 1 AND i.account_id = #{accountId}
              AND c.period_from <= #{to} AND c.period_to >= #{from}
            ORDER BY c.period_to, c.id
            LIMIT 1
            """)
    ClosedPeriodRow selectOverlap(@Param("accountId") long accountId,
                                  @Param("from") LocalDate from, @Param("to") LocalDate to);

    /**
     * 更晚的已结账区间（反结账前置校验）：只允许剥「该账户最后一期」，
     * 有更晚的已结账批次必须先重开它，否则历史会出现「中间挖空」。
     */
    @Select("""
            SELECT c.close_no, c.period_from, c.period_to, i.closing_balance
            FROM pms_account_close_item i
            JOIN pms_account_close c ON c.id = i.close_id AND c.deleted = 0
            WHERE i.deleted = 0 AND c.status = 1 AND i.account_id = #{accountId}
              AND c.period_to > #{periodTo}
            ORDER BY c.period_to, c.id
            LIMIT 1
            """)
    ClosedPeriodRow selectLaterClosed(@Param("accountId") long accountId,
                                      @Param("periodTo") LocalDate periodTo);
}
