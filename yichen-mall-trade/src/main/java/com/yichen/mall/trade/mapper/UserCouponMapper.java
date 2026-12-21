package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.UserCoupon;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 用户优惠券 Mapper：状态变更一律条件更新，禁止整行覆盖。
 */
public interface UserCouponMapper extends BaseMapper<UserCoupon> {

    /**
     * 下单锁券：未使用 → 已使用并绑定订单。
     *
     * @return 1 锁定成功；0 券已被使用或不属于该用户
     */
    @Update("UPDATE mkt_user_coupon SET status = 1, order_id = #{orderId}, used_at = #{now} "
            + "WHERE id = #{id} AND user_id = #{userId} AND status = 0 AND deleted = 0")
    int lockForOrder(@Param("id") Long id, @Param("userId") Long userId,
                     @Param("orderId") Long orderId, @Param("now") LocalDateTime now);

    /**
     * 退券：已使用 → 未使用（已过期则直接置过期），并解绑订单。
     *
     * @return 受影响行数；0 说明券不处于已使用状态
     */
    @Update("UPDATE mkt_user_coupon SET status = CASE WHEN expire_at <= #{now} THEN 2 ELSE 0 END, "
            + "order_id = NULL, used_at = NULL "
            + "WHERE id = #{id} AND status = 1 AND deleted = 0")
    int release(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** 懒过期：把该用户已到期未使用的券批量置为过期。 */
    @Update("UPDATE mkt_user_coupon SET status = 2 "
            + "WHERE user_id = #{userId} AND status = 0 AND expire_at <= #{now} AND deleted = 0")
    int expireUnused(@Param("userId") Long userId, @Param("now") LocalDateTime now);
}
