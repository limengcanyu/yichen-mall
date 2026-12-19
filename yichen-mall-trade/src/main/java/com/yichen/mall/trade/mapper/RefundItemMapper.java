package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.RefundItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 退款单明细 Mapper。
 *
 * <p>「已退数量」按 order_item 聚合、只统计终态「已退款」的售后单：
 * 待审核/待退货/待收货都不算已退，否则买家撤销或商家拒绝后名额就丢了。
 */
@Mapper
public interface RefundItemMapper extends BaseMapper<RefundItem> {

    @Select("SELECT * FROM oms_refund_item WHERE refund_id = #{refundId} AND deleted = 0 "
            + "ORDER BY id")
    List<RefundItem> selectByRefundId(@Param("refundId") Long refundId);

    /**
     * 某条订单明细已成功退掉的数量（仅 status=1 已退款计入）。
     */
    @Select("SELECT COALESCE(SUM(ri.quantity), 0) FROM oms_refund_item ri "
            + "JOIN oms_refund r ON r.id = ri.refund_id AND r.deleted = 0 AND r.status = 1 "
            + "WHERE ri.order_item_id = #{orderItemId} AND ri.deleted = 0")
    int sumRefundedQuantity(@Param("orderItemId") Long orderItemId);

    /**
     * 某条订单明细已换货完成的数量（type=3 且 status=7）。
     *
     * <p>换货不退钱但同样消耗「这件商品还能不能售后」的名额，
     * 否则买家可以换完再退，同一件商品被反复处理。
     */
    @Select("SELECT COALESCE(SUM(ri.quantity), 0) FROM oms_refund_item ri "
            + "JOIN oms_refund r ON r.id = ri.refund_id AND r.deleted = 0 "
            + "AND r.status = 7 AND r.refund_type = 3 "
            + "WHERE ri.order_item_id = #{orderItemId} AND ri.deleted = 0")
    int sumExchangedQuantity(@Param("orderItemId") Long orderItemId);
}
