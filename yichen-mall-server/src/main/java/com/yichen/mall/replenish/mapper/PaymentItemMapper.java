package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.PaymentItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 付款冲销明细（M71）。撤销付款时本表不动（金额按付款单 status 过滤）。
 */
@Mapper
public interface PaymentItemMapper extends BaseMapper<PaymentItem> {

    /**
     * 某张付款单的冲销明细（{@code id asc}，与登记顺序一致）。
     *
     * <p>M80 起逐行带发票号：{@code invoice_id} 为空的是历史无票付款，左连接取不到票号即 {@code null}。
     * 列顺序必须与 {@link PaymentItemRow} 字段一致（record 位置映射）。
     */
    @Select("""
            SELECT i.id, i.receipt_id, i.receipt_no, i.invoice_id, inv.invoice_no, i.amount
            FROM pms_payment_item i
            LEFT JOIN pms_purchase_invoice inv ON inv.id = i.invoice_id AND inv.deleted = 0
            WHERE i.deleted = 0 AND i.payment_id = #{paymentId}
            ORDER BY i.id ASC
            """)
    List<PaymentItemRow> selectByPayment(@Param("paymentId") Long paymentId);
}
