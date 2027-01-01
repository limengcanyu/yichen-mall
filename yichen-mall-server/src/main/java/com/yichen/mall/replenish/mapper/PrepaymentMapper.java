package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.Prepayment;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 预付单的<b>写路径</b>（M84，M85 加「已退回」这一侧；只读查询见 {@link PrepaymentQueryMapper}）。
 *
 * <p>五条约定：
 *
 * <ol>
 *   <li><b>额度只用条件 UPDATE 守</b>：{@link #applyUsed} 的
 *       {@code used + delta <= amount - refunded}、{@link #addRefunded} 的
 *       {@code used + refunded + delta <= amount} 是并发冲抵 / 退回的唯一闸门，
 *       0 行就代表别人先用了，调用方必须报错而不是重试；</li>
 *   <li><b>状态迁移都是条件 UPDATE</b>：{@link #markUsedUp} / {@link #reopen} /
 *       {@link #markRefunded} / {@link #reopenRefunded} / {@link #voidOne}
 *       都带前置状态，重复调用幂等（0 行不代表失败，回查即可）；</li>
 *   <li><b>「已用完」与「已退回」都表示没有可动余额</b>：前者 {@code used = amount}、
 *       后者 {@code refunded = amount}；两者互斥（先 markRefunded 再 markUsedUp）；</li>
 *   <li><b>作废只接受完全未动过</b>：{@code used_amount = 0 AND refunded_amount = 0}；
 *       已经换成应付或已经退回来的钱都不能凭空抹掉；</li>
 *   <li>自定义 {@code @Update} 不走 MP 逻辑删除，{@code deleted = 0} 手写。</li>
 * </ol>
 */
@Mapper
public interface PrepaymentMapper extends BaseMapper<Prepayment> {

    /**
     * 占用预付余额：{@code used_amount += delta}，条件是「还有这么多可冲抵余额」。
     *
     * <p>M85 起上限是 {@code amount - refunded_amount}：已经退回给供应商的钱不能再被冲抵。
     *
     * <p>返回 0 = 余额不足（并发被抢）或单子已作废，调用方统一报「预付余额不足，请刷新后重试」。
     * 状态 {@code IN (1, 2)} 是因为「刚用完但状态延迟」也算有效。
     */
    @Update("""
            UPDATE pms_prepayment
            SET used_amount = used_amount + #{delta}
            WHERE id = #{id} AND deleted = 0 AND status IN (1, 2)
              AND used_amount + #{delta} <= amount - refunded_amount
            """)
    int applyUsed(@Param("id") long id, @Param("delta") BigDecimal delta);

    /** 归还预付余额（撤销付款）：{@code used_amount -= delta}，不许减成负数。 */
    @Update("""
            UPDATE pms_prepayment
            SET used_amount = used_amount - #{delta}
            WHERE id = #{id} AND deleted = 0 AND used_amount >= #{delta}
            """)
    int releaseUsed(@Param("id") long id, @Param("delta") BigDecimal delta);

    /** 没有可冲抵余额即置 2：{@code used + refunded = amount} 且「不是全退」（全退走 4）。 */
    @Update("""
            UPDATE pms_prepayment
            SET status = 2
            WHERE id = #{id} AND deleted = 0 AND status = 1
              AND used_amount + refunded_amount >= amount AND refunded_amount < amount
            """)
    int markUsedUp(@Param("id") long id);

    /** 撤销付款把余额还回来时，{@code 2 已用完 → 1 有效}。 */
    @Update("""
            UPDATE pms_prepayment
            SET status = 1
            WHERE id = #{id} AND deleted = 0 AND status = 2
              AND used_amount + refunded_amount < amount
            """)
    int reopen(@Param("id") long id);

    /**
     * 占用可退余额（登记退回）：{@code refunded_amount += delta}，
     * 条件是「{@code used + refunded + delta <= amount}」。
     *
     * <p>返回 0 = 可退余额不足（并发被抢）或单子已作废，调用方报「退回失败，请刷新后重试」。
     */
    @Update("""
            UPDATE pms_prepayment
            SET refunded_amount = refunded_amount + #{delta}
            WHERE id = #{id} AND deleted = 0 AND status IN (1, 2)
              AND used_amount + refunded_amount + #{delta} <= amount
            """)
    int addRefunded(@Param("id") long id, @Param("delta") BigDecimal delta);

    /** 归还可退余额（撤销退回）：{@code refunded_amount -= delta}，不许减成负数。 */
    @Update("""
            UPDATE pms_prepayment
            SET refunded_amount = refunded_amount - #{delta}
            WHERE id = #{id} AND deleted = 0 AND refunded_amount >= #{delta}
            """)
    int releaseRefunded(@Param("id") long id, @Param("delta") BigDecimal delta);

    /** 退回追平总额即置 4「已退回」：钱全回来了，不再计任何余额。 */
    @Update("""
            UPDATE pms_prepayment
            SET status = 4
            WHERE id = #{id} AND deleted = 0 AND status IN (1, 2)
              AND refunded_amount >= amount
            """)
    int markRefunded(@Param("id") long id);

    /** 撤销退回后 {@code 4 已退回 → 1 有效}（退回额已回落、又有了可动余额）。 */
    @Update("""
            UPDATE pms_prepayment
            SET status = 1
            WHERE id = #{id} AND deleted = 0 AND status = 4 AND refunded_amount < amount
            """)
    int reopenRefunded(@Param("id") long id);

    /**
     * 作废：仅 {@code status IN (1,2) AND used_amount = 0 AND refunded_amount = 0}；
     * 0 行由调用方回查决定是幂等还是报错。
     */
    @Update("""
            UPDATE pms_prepayment
            SET status = 3, voided_at = #{voidedAt}, void_reason = #{reason}
            WHERE id = #{id} AND deleted = 0 AND status IN (1, 2)
              AND used_amount = 0 AND refunded_amount = 0
            """)
    int voidOne(@Param("id") long id, @Param("voidedAt") LocalDateTime voidedAt,
                @Param("reason") String reason);

    /**
     * 当日已用最大序号（单号撞号现查顺延）。
     *
     * <p>按<b>单号前缀</b>取而不是按 {@code pay_date}：单号里的日期段是登记当天，
     * 预付款业务日期允许回填过去（M71 同规则），按 pay_date 查会漏掉「今天登记、日期填昨天」的单。
     */
    @Select("""
            SELECT COALESCE(MAX(CAST(SUBSTRING(prepay_no, 11) AS UNSIGNED)), 0)
            FROM pms_prepayment
            WHERE deleted = 0 AND prepay_no LIKE CONCAT(#{prefix}, '%')
            """)
    int maxSeqOfPrefix(@Param("prefix") String prefix);
}
