package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.Order;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 订单 Mapper。
 *
 * <p>状态流转一律走 {@link #transitStatus}：带「当前状态」条件的原子更新，
 * 以受影响行数判定是否抢到流转权。禁止再「先读状态、校验、updateById 整行覆盖」，
 * 否则并发下会丢失更新（例如支付与超时关单互相覆盖）。
 */
public interface OrderMapper extends BaseMapper<Order> {

    /**
     * 排他读取订单行：创建支付单时用它串行化同一订单的并发请求，
     * 避免「先查待支付单再插入」之间被另一个请求插队造出两张支付单。
     */
    @Select("SELECT * FROM oms_order WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    Order selectByIdForUpdate(@Param("id") Long id);

    /**
     * 条件状态流转：仅当数据库中的当前状态等于 {@code fromStatus} 时才变更。
     *
     * <p>时间字段只在参数非空时更新（COALESCE），避免把已有时间覆盖成 null。
     *
     * @return 受影响行数；0 表示状态已被其它事务改变，本次流转未生效
     */
    @Update("UPDATE oms_order SET status = #{toStatus}, "
            + "pay_time = COALESCE(#{payTime,jdbcType=TIMESTAMP}, pay_time), "
            + "cancel_time = COALESCE(#{cancelTime,jdbcType=TIMESTAMP}, cancel_time) "
            + "WHERE id = #{orderId} AND status = #{fromStatus} AND deleted = 0")
    int transitStatus(@Param("orderId") Long orderId,
                      @Param("fromStatus") int fromStatus,
                      @Param("toStatus") int toStatus,
                      @Param("payTime") LocalDateTime payTime,
                      @Param("cancelTime") LocalDateTime cancelTime);

    /**
     * 确认收货：状态与确认收货时间在同一条 UPDATE 里落库。
     *
     * <p>拆成「先流转再补时间」会在两步之间留下没有 finish_time 的已完成订单，
     * 售后期限在那段时间里无法判定，因此必须原子写入。
     *
     * @return 受影响行数；0 表示状态已被其它事务改变，本次流转未生效
     */
    @Update("UPDATE oms_order SET status = #{toStatus}, finish_time = #{finishTime} "
            + "WHERE id = #{orderId} AND status = #{fromStatus} AND deleted = 0")
    int confirmReceipt(@Param("orderId") Long orderId,
                       @Param("fromStatus") int fromStatus,
                       @Param("toStatus") int toStatus,
                       @Param("finishTime") LocalDateTime finishTime);

    /**
     * 发货：状态与发货时间在同一条 UPDATE 里落库。
     *
     * <p>发货时间是自动确认收货的起算点，拆成两步会留下没有 ship_time 的已发货订单，
     * 自动确认只能退回 {@code updated_at} 兜底，判定就不准了。
     *
     * @return 受影响行数；0 表示状态已被其它事务改变，本次流转未生效
     */
    @Update("UPDATE oms_order SET status = #{toStatus}, ship_time = #{shipTime}, "
            + "ship_company = #{shipCompany}, ship_no = #{shipNo} "
            + "WHERE id = #{orderId} AND status = #{fromStatus} AND deleted = 0")
    int shipOrder(@Param("orderId") Long orderId,
                  @Param("fromStatus") int fromStatus,
                  @Param("toStatus") int toStatus,
                  @Param("shipTime") LocalDateTime shipTime,
                  @Param("shipCompany") String shipCompany,
                  @Param("shipNo") String shipNo);

    /**
     * 自动确认收货：已发货且发货满 N 天的订单转「已完成」，并原子写入确认收货时间。
     *
     * <p>{@code ship_time} 为空的历史订单用 {@code updated_at} 兜底；条件全部落在 WHERE 里，
     * 与买家手动确认并发时只有一次能命中 status=2，另一次影响 0 行。
     *
     * @return 受影响行数；0 表示已被手动确认/退款中/未到阈值，本次不生效
     */
    @Update("UPDATE oms_order SET status = #{toStatus}, finish_time = #{finishTime} "
            + "WHERE id = #{orderId} AND status = #{fromStatus} AND deleted = 0 "
            + "AND COALESCE(ship_time, updated_at) <= #{cutoff}")
    int autoConfirm(@Param("orderId") Long orderId,
                    @Param("fromStatus") int fromStatus,
                    @Param("toStatus") int toStatus,
                    @Param("cutoff") LocalDateTime cutoff,
                    @Param("finishTime") LocalDateTime finishTime);

    /** 已发货且发货满阈值的订单（自动确认任务的候选集）。 */
    @Select("SELECT * FROM oms_order WHERE status = #{status} AND deleted = 0 "
            + "AND COALESCE(ship_time, updated_at) <= #{cutoff} ORDER BY id ASC LIMIT #{limit}")
    List<Order> selectShippedBefore(@Param("status") int status,
                                    @Param("cutoff") LocalDateTime cutoff,
                                    @Param("limit") int limit);

    /** 按状态聚合订单数，供管理端概览使用（全量，不受分页影响）。 */
    @Select("SELECT status AS status_val, COUNT(*) AS order_count FROM oms_order "
            + "WHERE deleted = 0 GROUP BY status")
    List<Map<String, Object>> countGroupByStatus();

    /** 累计交易额：已支付/已发货/已完成的实付金额之和。 */
    @Select("SELECT COALESCE(SUM(pay_amount), 0) AS amount FROM oms_order "
            + "WHERE deleted = 0 AND status IN (1, 2, 3)")
    BigDecimal sumPaidAmount();

    /** 按自然日聚合订单数（自 since 起），供近 7 天趋势使用。 */
    @Select("SELECT DATE(created_at) AS day_key, COUNT(*) AS day_count FROM oms_order "
            + "WHERE deleted = 0 AND created_at >= #{since} GROUP BY DATE(created_at)")
    List<Map<String, Object>> countDailySince(@Param("since") LocalDateTime since);

    /** 区间 GMV：支付时间落在 [start, end) 的订单实付合计（含之后退款的单）。 */
    @Select("SELECT COALESCE(SUM(pay_amount), 0) AS amount FROM oms_order "
            + "WHERE deleted = 0 AND pay_time >= #{start} AND pay_time < #{end}")
    BigDecimal sumPayAmountBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    /** 区间下单数：创建时间落在 [start, end) 的订单数。 */
    @Select("SELECT COUNT(*) FROM oms_order "
            + "WHERE deleted = 0 AND created_at >= #{start} AND created_at < #{end}")
    long countCreatedBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    /** 区间付款单数：支付时间落在 [start, end) 的订单数。 */
    @Select("SELECT COUNT(*) FROM oms_order "
            + "WHERE deleted = 0 AND pay_time >= #{start} AND pay_time < #{end}")
    long countPaidBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    /** 按支付自然日聚合付款单数与 GMV，供看板双序列趋势使用。 */
    @Select("SELECT DATE(pay_time) AS day_key, COUNT(*) AS order_count, "
            + "COALESCE(SUM(pay_amount), 0) AS pay_sum FROM oms_order "
            + "WHERE deleted = 0 AND pay_time >= #{start} AND pay_time < #{end} "
            + "GROUP BY DATE(pay_time)")
    List<Map<String, Object>> countDailyPaidBetween(@Param("start") LocalDateTime start,
                                                    @Param("end") LocalDateTime end);

    /**
     * 占用退款额度：申请售后时累加 refunded_amount，超过实付金额直接 0 行。
     *
     * <p>用条件更新而不是「先读余额再判断」，是为了让并发的两次申请串行化：
     * 后到的那次看到的是已累加的值，不会再退第二遍。
     */
    @Update("UPDATE oms_order SET refunded_amount = refunded_amount + #{amount} "
            + "WHERE id = #{orderId} AND deleted = 0 "
            + "AND refunded_amount + #{amount} <= pay_amount - freight_amount")
    int reserveRefundAmount(@Param("orderId") Long orderId, @Param("amount") BigDecimal amount);

    /**
     * 退回运费（M29）：整单退款时一次性把运费记为已退。
     *
     * <p>{@code refunded_freight = 0} 是幂等条件：重复调用（重试、并发两笔同时走到整单退款）
     * 只有第一次生效，不会把运费退两遍；金额取订单自己的快照，不依赖调用方传参。
     *
     * @return 受影响行数；0 表示已经退过或订单不存在
     */
    @Update("UPDATE oms_order SET refunded_freight = freight_amount "
            + "WHERE id = #{orderId} AND deleted = 0 AND refunded_freight = 0")
    int markRefundedFreight(@Param("orderId") Long orderId);

    /** 写入本单获得的积分（M32）：支付成功时由积分服务回写，重放也只覆盖同一个值。 */
    @Update("UPDATE oms_order SET earned_points = #{earnedPoints} WHERE id = #{orderId} AND deleted = 0")
    int markEarnedPoints(@Param("orderId") Long orderId, @Param("earnedPoints") int earnedPoints);

    /** 释放退款额度：拒绝/撤销时把申请占用的金额退回，GREATEST 兜底不出现负数。 */
    @Update("UPDATE oms_order SET refunded_amount = GREATEST(refunded_amount - #{amount}, 0) "
            + "WHERE id = #{orderId} AND deleted = 0")
    int releaseRefundAmount(@Param("orderId") Long orderId, @Param("amount") BigDecimal amount);
}
