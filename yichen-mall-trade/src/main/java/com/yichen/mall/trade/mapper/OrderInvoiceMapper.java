package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.OrderInvoice;
import org.apache.ibatis.annotations.Mapper;

/**
 * 订单开票申请 Mapper（M78）。
 *
 * <p>状态流转（开票 / 驳回 / 撤销）在 Service 里用 {@code eq(status, 0)} 条件 UPDATE 完成，
 * 以受影响行数判定是否抢到流转权；这里只保留基础 CRUD，不加自带语义的 {@code @Select}。
 */
@Mapper
public interface OrderInvoiceMapper extends BaseMapper<OrderInvoice> {
}
