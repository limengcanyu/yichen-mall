package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.OrderInvoiceRed;
import org.apache.ibatis.annotations.Mapper;

/**
 * 销项发票红冲单 Mapper（M81）。
 *
 * <p>红冲单是追加型事实：只插不更不删（{@code deleted} 只作为逻辑删除列存在，业务上从不置 1）。
 * 因此这里只保留基础 CRUD，不写任何自带语义的 {@code @Select}／{@code @Update}——
 * 累计与 KPI 属于只读聚合，放在 {@link OrderInvoiceQueryMapper}。
 */
@Mapper
public interface OrderInvoiceRedMapper extends BaseMapper<OrderInvoiceRed> {
}
