package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.RefundPay;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 换货补款单 Mapper：按退款单查最近一张、按单号加锁、条件更新为已支付。
 */
public interface RefundPayMapper extends BaseMapper<RefundPay> {

    /** 某张售后单最近一张补款单（待支付复用、已支付展示）。 */
    @Select("SELECT * FROM oms_refund_pay WHERE refund_id = #{refundId} AND deleted = 0 "
            + "ORDER BY id DESC LIMIT 1")
    RefundPay selectLatestByRefundId(@Param("refundId") Long refundId);

    /** 回调/确认时按补款单号加行锁，保证同一笔只结算一次。 */
    @Select("SELECT * FROM oms_refund_pay WHERE pay_no = #{payNo} AND deleted = 0 FOR UPDATE")
    RefundPay selectForUpdateByPayNo(@Param("payNo") String payNo);

    /** 线上支付成功：0 待支付 → 1 已支付。 */
    @Update("UPDATE oms_refund_pay SET status = 1, pay_time = #{payTime}, "
            + "callback_body = #{callbackBody} WHERE id = #{id} AND status = 0 AND deleted = 0")
    int markPaid(@Param("id") Long id,
                 @Param("payTime") LocalDateTime payTime,
                 @Param("callbackBody") String callbackBody);

    /** 线下收款：把待支付单直接落已支付，并记渠道与备注。 */
    @Update("UPDATE oms_refund_pay SET status = 1, pay_time = #{payTime}, channel = 'offline', "
            + "payer_note = #{note} WHERE id = #{id} AND status = 0 AND deleted = 0")
    int markOfflinePaid(@Param("id") Long id,
                        @Param("payTime") LocalDateTime payTime,
                        @Param("note") String note);
}
