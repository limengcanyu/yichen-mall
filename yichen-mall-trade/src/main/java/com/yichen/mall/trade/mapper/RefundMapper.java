package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.Refund;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 退款单 Mapper。
 *
 * <p>所有状态流转一律走 {@link #transitStatus}：带「当前状态」条件的原子更新，
 * 以受影响行数判定是否抢到流转权，避免并发下重复退款（两个管理员同时点同意）。
 */
@Mapper
public interface RefundMapper extends BaseMapper<Refund> {

    /**
     * 排他读取：同一订单的退款申请并发时，先锁订单行再查「是否已有待审核单」，
     * 由服务层配合使用，这里提供按订单查最近一条的读法。
     */
    @Select("SELECT * FROM oms_refund WHERE order_id = #{orderId} AND deleted = 0 "
            + "ORDER BY id DESC LIMIT 1")
    Refund selectLatestByOrderId(@Param("orderId") Long orderId);

    @Select("SELECT * FROM oms_refund WHERE order_id = #{orderId} AND status = 0 AND deleted = 0 "
            + "ORDER BY id DESC LIMIT 1")
    Refund selectPendingByOrderId(@Param("orderId") Long orderId);

    @Select("SELECT COUNT(*) FROM oms_refund WHERE status = #{status} AND deleted = 0")
    long countByStatus(@Param("status") int status);

    /** 区间退款金额：退款到账（status=1）且退款时间落在 [start, end) 的合计。 */
    @Select("SELECT COALESCE(SUM(amount), 0) FROM oms_refund "
            + "WHERE deleted = 0 AND status = 1 AND refund_time >= #{start} AND refund_time < #{end}")
    BigDecimal sumRefundedBetween(@Param("start") LocalDateTime start,
                                            @Param("end") LocalDateTime end);

    /** 区间退款单数（M51）：与 {@link #sumRefundedBetween} 同口径，结算单的退款笔数用。 */
    @Select("SELECT COUNT(*) FROM oms_refund "
            + "WHERE deleted = 0 AND status = 1 AND refund_time >= #{start} AND refund_time < #{end}")
    long countRefundedBetween(@Param("start") LocalDateTime start,
                              @Param("end") LocalDateTime end);

    /** 批量取若干订单的售后单（倒序），供列表页聚合「售后中 / 售后 N 件」标签。 */
    @Select("<script>SELECT * FROM oms_refund WHERE deleted = 0 AND order_id IN "
            + "<foreach collection='orderIds' item='id' open='(' separator=',' close=')'>#{id}</foreach> "
            + "ORDER BY id DESC</script>")
    List<Refund> listByOrderIds(@Param("orderIds") List<Long> orderIds);

    /** 买家有售后记录的订单 ID（去重），供订单列表「售后」页签过滤。 */
    @Select("SELECT DISTINCT order_id FROM oms_refund WHERE user_id = #{userId} AND deleted = 0")
    List<Long> listOrderIdsByUser(@Param("userId") Long userId);

    @Select("SELECT * FROM oms_refund WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    Refund selectByIdForUpdate(@Param("id") Long id);

    /**
     * 记录退货轨迹同步时间（M38）：只更新这一列，避免整行覆盖；
     * 不参与状态机，任何状态的售后单都可以刷新轨迹。
     */
    @Update("UPDATE oms_refund SET return_trace_synced_at = #{syncedAt} "
            + "WHERE id = #{id} AND deleted = 0")
    int touchReturnTraceSyncedAt(@Param("id") Long id,
                                 @Param("syncedAt") LocalDateTime syncedAt);

    /**
     * 条件更新状态：只有当前仍是 fromStatus 才能改，返回 0 表示已被他人推进。
     */
    @Update("UPDATE oms_refund SET status = #{toStatus}, "
            + "reject_reason = #{rejectReason}, operator = #{operator}, "
            + "audit_time = #{auditTime}, refund_time = #{refundTime}, "
            + "channel = #{channel}, channel_refund_no = #{channelRefundNo} "
            + "WHERE id = #{id} AND status = #{fromStatus} AND deleted = 0")
    int transitStatus(@Param("id") Long id,
                      @Param("fromStatus") int fromStatus,
                      @Param("toStatus") int toStatus,
                      @Param("rejectReason") String rejectReason,
                      @Param("operator") String operator,
                      @Param("auditTime") LocalDateTime auditTime,
                      @Param("refundTime") LocalDateTime refundTime,
                      @Param("channel") String channel,
                      @Param("channelRefundNo") String channelRefundNo);

    /**
     * 回写渠道退款信息：资金已在渠道侧受理后补录凭证，不做状态条件，
     * 重复回写同值无副作用（渠道退款号按 refundNo 幂等）。
     */
    @Update("UPDATE oms_refund SET channel = #{channel}, channel_refund_no = #{channelRefundNo} "
            + "WHERE id = #{id} AND deleted = 0")
    int updateChannelInfo(@Param("id") Long id,
                          @Param("channel") String channel,
                          @Param("channelRefundNo") String channelRefundNo);

    /**
     * 该订单是否已有进行中的售后单（待审核 / 待买家退货 / 待商家收货 / 待商家补发 / 待买家补款）。
     *
     * <p>白名单必须与 {@link com.yichen.mall.trade.enums.RefundStatus#inProgress()} 完全一致：
     * M86 之前这里漏了 8 待买家补款，导致「换货单停在等补款」时 Java 认为还在流程中、
     * SQL 却不拦，同一订单还能再发起一张新售后（两处口径漂移的静默失效）。
     */
    @Select("SELECT * FROM oms_refund WHERE order_id = #{orderId} AND deleted = 0 "
            + "AND status IN (0, 4, 5, 6, 8) ORDER BY id DESC LIMIT 1")
    Refund selectInProgressByOrderId(@Param("orderId") Long orderId);

    /**
     * 待买家退货且锚点已过境的售后单（M86 超时关闭候选）。
     *
     * <p>锚点 = {@code audit_time}（商家同意进 4 的时刻），历史脏数据兜 {@code updated_at}；
     * SQL 只做粗筛（锚点早于 {@code cutoff}），精确的「到期日当天仍可操作」口径
     * 由 {@code ReturnTimeoutWindow.expired} 在服务层复核，两处不会漂移。
     */
    @Select("SELECT * FROM oms_refund WHERE deleted = 0 AND status = 4 "
            + "AND COALESCE(audit_time, updated_at) < #{cutoff} "
            + "ORDER BY COALESCE(audit_time, updated_at), id")
    List<Refund> selectExpiredWaitReturn(@Param("cutoff") LocalDateTime cutoff);

    /** 订单的全部售后记录（倒序），买家售后页签用。 */
    @Select("SELECT * FROM oms_refund WHERE order_id = #{orderId} AND deleted = 0 ORDER BY id DESC")
    java.util.List<Refund> listByOrderId(@Param("orderId") Long orderId);

    /**
     * 退货退款审核通过：0 待审核 → 4 待买家退货。不退款、不回补库存，
     * 只记录审核时间与审核人。
     */
    @Update("UPDATE oms_refund SET status = 4, audit_time = #{auditTime}, operator = #{operator} "
            + "WHERE id = #{id} AND status = 0 AND deleted = 0")
    int transitToWaitReturn(@Param("id") Long id,
                            @Param("operator") String operator,
                            @Param("auditTime") LocalDateTime auditTime);

    /** 买家填写退货物流：4 待买家退货 → 5 待商家收货。 */
    @Update("UPDATE oms_refund SET status = 5, return_company = #{company}, "
            + "return_tracking_no = #{trackingNo}, return_time = #{returnTime} "
            + "WHERE id = #{id} AND status = 4 AND deleted = 0")
    int transitToWaitReceive(@Param("id") Long id,
                             @Param("company") String company,
                             @Param("trackingNo") String trackingNo,
                             @Param("returnTime") LocalDateTime returnTime);

    /** 商家确认收货：5 待商家收货 → 1 已退款，记录收货人与到账时间。 */
    @Update("UPDATE oms_refund SET status = 1, receive_time = #{receiveTime}, "
            + "receive_operator = #{operator}, refund_time = #{refundTime} "
            + "WHERE id = #{id} AND status = 5 AND deleted = 0")
    int transitToRefundedAfterReceive(@Param("id") Long id,
                                      @Param("operator") String operator,
                                      @Param("receiveTime") LocalDateTime receiveTime,
                                      @Param("refundTime") LocalDateTime refundTime);

    /**
     * 换货：商家确认收货，5 待商家收货 → 6 待商家补发。不退款、不回补资金额度，
     * 退回商品的库存回补由服务层在同一事务内完成。
     */
    @Update("UPDATE oms_refund SET status = 6, receive_time = #{receiveTime}, "
            + "receive_operator = #{operator} "
            + "WHERE id = #{id} AND status = 5 AND deleted = 0")
    int transitToWaitReship(@Param("id") Long id,
                            @Param("operator") String operator,
                            @Param("receiveTime") LocalDateTime receiveTime);

    /**
     * 换货：商家确认收货且需要补收差价，5 待商家收货 → 8 待买家补款。
     * 库存回补仍由服务层在同一事务内完成。
     */
    @Update("UPDATE oms_refund SET status = 8, receive_time = #{receiveTime}, "
            + "receive_operator = #{operator} "
            + "WHERE id = #{id} AND status = 5 AND deleted = 0")
    int transitToWaitDiffPay(@Param("id") Long id,
                             @Param("operator") String operator,
                             @Param("receiveTime") LocalDateTime receiveTime);

    /**
     * 补款到账：8 待买家补款 → 6 待商家补发，记录补款时间。
     */
    @Update("UPDATE oms_refund SET status = 6, diff_pay_time = #{payTime} "
            + "WHERE id = #{id} AND status = 8 AND deleted = 0")
    int transitToWaitReshipAfterDiffPay(@Param("id") Long id,
                                        @Param("payTime") LocalDateTime payTime);

    /**
     * 换货补发：6 待商家补发 → 7 换货完成，记录补发物流。
     */
    @Update("UPDATE oms_refund SET status = 7, reship_company = #{company}, "
            + "reship_tracking_no = #{trackingNo}, reship_time = #{reshipTime} "
            + "WHERE id = #{id} AND status = 6 AND deleted = 0")
    int transitToExchanged(@Param("id") Long id,
                           @Param("company") String company,
                           @Param("trackingNo") String trackingNo,
                           @Param("reshipTime") LocalDateTime reshipTime);

    /**
     * 回写换规格差价退款凭证：补发完成时调用一次。
     *
     * <p>不做状态条件——资金已在渠道侧受理，重复回写同值无副作用；
     * 渠道按派生单号 {refundNo}D 幂等，服务层另用 diff_refund_no 非空做短路。
     */
    @Update("UPDATE oms_refund SET diff_refund_no = #{diffRefundNo}, "
            + "diff_refund_time = #{diffRefundTime} WHERE id = #{id} AND deleted = 0")
    int updateDiffRefund(@Param("id") Long id,
                         @Param("diffRefundNo") String diffRefundNo,
                         @Param("diffRefundTime") LocalDateTime diffRefundTime);

    /**
     * 买家撤销：待审核（0）与待买家退货（4）可撤；待商家收货（5）货已在路上，
     * 由商家流程处理，不允许买家直接撤销。
     */
    @Update("UPDATE oms_refund SET status = 3, operator = #{operator} "
            + "WHERE id = #{id} AND status = #{fromStatus} AND deleted = 0")
    int transitCancel(@Param("id") Long id,
                      @Param("fromStatus") int fromStatus,
                      @Param("operator") String operator);

    /**
     * 超时关闭（M86）：4 待买家退货 → 9 已超时关闭，记关闭原因、关闭时间与操作人。
     *
     * <p>带「当前仍是 fromStatus」条件：并发下定时任务与管理端手动清理只有一个能关成功，
     * 0 行即被别人抢先，调用方按 SKIPPED 处理、不报错。
     */
    @Update("UPDATE oms_refund SET status = 9, close_reason = #{reason}, close_time = #{closeTime}, "
            + "operator = #{operator} WHERE id = #{id} AND status = #{fromStatus} AND deleted = 0")
    int transitClose(@Param("id") Long id,
                     @Param("fromStatus") int fromStatus,
                     @Param("reason") String reason,
                     @Param("closeTime") LocalDateTime closeTime,
                     @Param("operator") String operator);
}
