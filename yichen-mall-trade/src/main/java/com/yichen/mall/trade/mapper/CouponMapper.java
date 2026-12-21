package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.Coupon;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 优惠券模板 Mapper。
 */
public interface CouponMapper extends BaseMapper<Coupon> {

    /**
     * 领券扣库存：带「启用 + 未领完」条件的自增，以受影响行数判定是否抢到。
     *
     * @return 1 领取成功；0 已领完或已停用
     */
    @Update("UPDATE mkt_coupon SET issued_count = issued_count + 1 "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND status = 1 "
            + "AND issued_count < total_count AND deleted = 0")
    int claimStock(@Param("id") Long id, @Param("tenantId") Long tenantId);
}
