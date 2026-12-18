package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.Refund;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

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

    @Select("SELECT * FROM oms_refund WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    Refund selectByIdForUpdate(@Param("id") Long id);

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
}
