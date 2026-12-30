package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.OrderInvoice;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 订单开票申请 Mapper（M78）。
 *
 * <p>状态流转（开票 / 驳回 / 撤销）在 Service 里用 {@code eq(status, 0)} 条件 UPDATE 完成，
 * 以受影响行数判定是否抢到流转权；这里只保留基础 CRUD，外加一个红冲用的行锁查询。
 */
@Mapper
public interface OrderInvoiceMapper extends BaseMapper<OrderInvoice> {

    /**
     * 红冲登记前锁住这张票的行（M81）：可红冲余额是「现算」的，两个管理员同时按同一余额各冲一次
     * 会双冲，靠行锁让第二次读到的是已扣减后的结果。
     */
    @Select("SELECT * FROM oms_order_invoice WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    OrderInvoice selectForUpdate(@Param("id") Long id);
}
