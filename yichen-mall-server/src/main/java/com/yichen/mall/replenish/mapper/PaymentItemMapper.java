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

    /** 某张付款单的冲销明细（{@code id asc}，与登记顺序一致）。 */
    @Select("""
            SELECT id, receipt_id, receipt_no, amount
            FROM pms_payment_item
            WHERE deleted = 0 AND payment_id = #{paymentId}
            ORDER BY id ASC
            """)
    List<PaymentItemRow> selectByPayment(@Param("paymentId") Long paymentId);
}
