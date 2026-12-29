package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.PurchaseInvoice;
import org.apache.ibatis.annotations.Mapper;

/** 采购发票头（M77）：列表/详情/作废都走 MyBatis-Plus 条件包装器，口径查询在 {@link PurchaseInvoiceQueryMapper}。 */
@Mapper
public interface PurchaseInvoiceMapper extends BaseMapper<PurchaseInvoice> {
}
