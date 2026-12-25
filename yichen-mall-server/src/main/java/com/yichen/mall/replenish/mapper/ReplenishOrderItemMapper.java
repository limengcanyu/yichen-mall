package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.ReplenishOrderItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 补货单明细（M55 快照 + M56 到货累加 + M58 检验拆数）。
 *
 * <p>到货累加只能走 {@link #addArrived} 条件 UPDATE：并发登记时以「剩余可到量」为准，
 * 不用 {@code updateById} 整行覆盖（会丢另一笔到货）。
 */
@Mapper
public interface ReplenishOrderItemMapper extends BaseMapper<ReplenishOrderItem> {

    /**
     * 累加明细到货进度：{@code arrived_qty + arrived <= suggest_qty} 才生效，
     * 超收/并发被抢返回 0。
     *
     * <p>M58 起同一条 UPDATE 里累加 {@code received_qty}（入库 = 合格 + 让步）与
     * {@code rejected_qty}（拒收）：三个数必须原子写，拆成多次 UPDATE 会在中途失败时
     * 留下 {@code arrived != received + rejected} 的坏数据。
     */
    @Update("UPDATE pms_replenish_order_item SET arrived_qty = arrived_qty + #{arrived}, "
            + "received_qty = received_qty + #{received}, rejected_qty = rejected_qty + #{rejected}, "
            + "updated_at = NOW() "
            + "WHERE id = #{id} AND deleted = 0 AND arrived_qty + #{arrived} <= suggest_qty")
    int addArrived(@Param("id") Long id, @Param("arrived") Integer arrived,
                   @Param("received") Integer received, @Param("rejected") Integer rejected);
}
