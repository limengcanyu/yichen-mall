package com.yichen.mall.payment.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.payment.entity.PayRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 支付记录 Mapper。
 */
@Mapper
public interface PayRecordMapper extends BaseMapper<PayRecord> {

    /**
     * 按支付单号加排他行锁读取：并发回调在同一支付单上串行化，
     * 保证「判断是否已支付 → 标记成功 → 驱动订单状态机」整体互斥。
     * 后到的请求在锁释放后以当前读看到 SUCCESS，走幂等分支直接返回。
     */
    @Select("SELECT * FROM oms_pay_record WHERE pay_no = #{payNo} AND deleted = 0 FOR UPDATE")
    PayRecord selectForUpdate(@Param("payNo") String payNo);

    /** 订单最近一笔支付成功的记录：退款时据此确定「钱是从哪个渠道进来的」。 */
    @Select("SELECT * FROM oms_pay_record WHERE order_id = #{orderId} AND status = 1 AND deleted = 0 "
            + "ORDER BY id DESC LIMIT 1")
    PayRecord selectSuccessByOrderId(@Param("orderId") Long orderId);
}
