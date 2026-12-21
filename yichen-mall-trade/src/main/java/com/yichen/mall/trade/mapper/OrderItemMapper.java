package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.OrderItem;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 订单明细 Mapper。
 */
public interface OrderItemMapper extends BaseMapper<OrderItem> {

    /**
     * 区间热销：已付款订单（支付时间落区间）的明细按 SPU 聚合件数与金额。
     *
     * <p>排序按件数、金额、SPU ID 三级兜底，同量时翻页/多次调用顺序稳定；
     * 商品被删时用 {@code LEFT JOIN} 保留聚合结果并回落「商品已删除」。
     */
    @Select("SELECT i.spu_id AS spu_id, COALESCE(s.name, '商品已删除') AS spu_name, "
            + "SUM(i.quantity) AS qty, COALESCE(SUM(i.total_amount), 0) AS amount "
            + "FROM oms_order_item i "
            + "JOIN oms_order o ON o.id = i.order_id AND o.deleted = 0 "
            + "  AND o.pay_time >= #{start} AND o.pay_time < #{end} "
            + "LEFT JOIN pms_spu s ON s.id = i.spu_id "
            + "WHERE i.deleted = 0 "
            + "GROUP BY i.spu_id, s.name "
            + "ORDER BY qty DESC, amount DESC, i.spu_id DESC LIMIT #{limit}")
    List<Map<String, Object>> selectHotProducts(@Param("start") LocalDateTime start,
                                                @Param("end") LocalDateTime end,
                                                @Param("limit") int limit);
}
