package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.ReplenishOrderItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Collection;
import java.util.List;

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

    /**
     * 批量统计「缺成本价」的明细行数（M61）：一次 IN 覆盖当前页，不给每张单一次单查。
     *
     * <p>{@code missingCostCount} 是现算值、不落列——成本价快照落库后不再变，
     * 但落一个计数列就要在每条写路径同步维护，收益不值。
     */
    @Select("""
            <script>
            SELECT order_id, COUNT(*) AS row_count
            FROM pms_replenish_order_item
            WHERE deleted = 0 AND cost_price IS NULL
              AND order_id IN
              <foreach collection="orderIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            GROUP BY order_id
            </script>
            """)
    List<MissingCostRow> countMissingCost(@Param("orderIds") Collection<Long> orderIds);
}
