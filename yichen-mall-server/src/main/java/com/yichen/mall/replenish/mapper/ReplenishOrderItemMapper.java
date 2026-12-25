package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.ReplenishOrderItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 补货单明细（M55 快照 + M56 到货累加）。
 *
 * <p>到货累加只能走 {@link #addArrived} 条件 UPDATE：并发登记时以「剩余可到量」为准，
 * 不用 {@code updateById} 整行覆盖（会丢另一笔到货）。
 */
@Mapper
public interface ReplenishOrderItemMapper extends BaseMapper<ReplenishOrderItem> {

    /**
     * 累加明细已到件数：{@code arrived_qty + qty <= suggest_qty} 才生效，超收/并发被抢返回 0。
     */
    @Update("UPDATE pms_replenish_order_item SET arrived_qty = arrived_qty + #{qty}, updated_at = NOW() "
            + "WHERE id = #{id} AND deleted = 0 AND arrived_qty + #{qty} <= suggest_qty")
    int addArrived(@Param("id") Long id, @Param("qty") Integer qty);
}
