package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.PrepaymentRefund;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 预付退回单的<b>写路径</b>（M85，只读查询见 {@link PrepaymentQueryMapper}）。
 *
 * <p>两条约定：
 *
 * <ol>
 *   <li><b>撤销只置状态</b>：{@link #voidOne} 带 {@code status = 0} 前置，重复调用幂等（0 行由调用方回查）；
 *       退回单额度（预付单的 {@code refunded_amount}）的回落由 {@code PrepaymentMapper.releaseRefunded} 负责；</li>
 *   <li>自定义 {@code @Update} 不走 MP 逻辑删除，{@code deleted = 0} 手写。</li>
 * </ol>
 */
@Mapper
public interface PrepaymentRefundMapper extends BaseMapper<PrepaymentRefund> {

    /** 撤销退回：仅 {@code status = 0}；0 行由调用方回查决定是幂等还是报错。 */
    @Update("""
            UPDATE pms_prepayment_refund
            SET status = 1, voided_at = #{voidedAt}, void_reason = #{reason}
            WHERE id = #{id} AND deleted = 0 AND status = 0
            """)
    int voidOne(@Param("id") long id, @Param("voidedAt") LocalDateTime voidedAt,
                @Param("reason") String reason);

    /**
     * 当日已用最大序号（单号撞号现查顺延）。
     *
     * <p>与预付单同规则：按<b>单号前缀</b>取，不按 {@code refund_date}——单号日期段是登记当天，
     * 退回日期允许回填过去。
     */
    @Select("""
            SELECT COALESCE(MAX(CAST(SUBSTRING(refund_no, 11) AS UNSIGNED)), 0)
            FROM pms_prepayment_refund
            WHERE deleted = 0 AND refund_no LIKE CONCAT(#{prefix}, '%')
            """)
    int maxSeqOfPrefix(@Param("prefix") String prefix);
}
