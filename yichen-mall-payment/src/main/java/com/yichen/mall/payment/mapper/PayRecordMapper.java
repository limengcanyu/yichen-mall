package com.yichen.mall.payment.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.payment.entity.PayRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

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

    /**
     * 对账用：某渠道某账期（左闭右开）的成功支付单，按 id 升序（M54）。
     *
     * <p><b>只读</b>：对账是旁路，绝不写支付单——差异只标记与留痕，补救仍走退款/补录。
     * 账期锚点是 {@code pay_time}，与看板 GMV、结算单同一口径。
     */
    @Select("SELECT * FROM oms_pay_record WHERE status = 1 AND deleted = 0 AND channel = #{channel} "
            + "AND pay_time >= #{from} AND pay_time < #{to} ORDER BY id ASC")
    java.util.List<PayRecord> selectSuccessForRecon(@Param("channel") String channel,
                                                    @Param("from") java.time.LocalDateTime from,
                                                    @Param("to") java.time.LocalDateTime to);

    /** 订单最近一笔支付成功的记录：退款时据此确定「钱是从哪个渠道进来的」。 */
    @Select("SELECT * FROM oms_pay_record WHERE order_id = #{orderId} AND status = 1 AND deleted = 0 "
            + "ORDER BY id DESC LIMIT 1")
    PayRecord selectSuccessByOrderId(@Param("orderId") Long orderId);

    /**
     * 待支付 → 成功（条件更新）：只有状态仍是 0 时才推进，返回 0 表示已被并发处理。
     *
     * <p>并发安全靠三层前置保证（支付单行锁、订单状态抢权、nonce 去重），
     * 这里再加一道状态条件，避免将来出现第二个写入口后退化为整行覆盖。
     */
    @Update("UPDATE oms_pay_record SET status = 1, pay_time = #{payTime}, callback_body = #{callbackBody} "
            + "WHERE id = #{id} AND status = 0 AND deleted = 0")
    int markSuccess(@Param("id") Long id, @Param("payTime") LocalDateTime payTime,
                    @Param("callbackBody") String callbackBody);

    /**
     * 回款归户（M73）：把成功支付单挂到资金账户上。
     *
     * <p>条件里带 {@code account_id IS NULL} 保证只归一次——重复回调、并发重放都不会覆盖首次归户
     * （后到的解析结果与首次不一致时，账面以先到者为准，避免同一笔钱被算进两个账户）。
     */
    @Update("UPDATE oms_pay_record SET account_id = #{accountId}, account_name = #{accountName} "
            + "WHERE id = #{id} AND deleted = 0 AND account_id IS NULL")
    int bindAccount(@Param("id") Long id, @Param("accountId") Long accountId,
                    @Param("accountName") String accountName);

    /** 待支付 → 已关闭（条件更新）：返回 0 表示已是终态，调用方按幂等处理。 */
    @Update("UPDATE oms_pay_record SET status = 3, callback_body = #{callbackBody} "
            + "WHERE id = #{id} AND status = 0 AND deleted = 0")
    int markClosed(@Param("id") Long id, @Param("callbackBody") String callbackBody);
}
