package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.PurchaseInvoiceItem;
import org.apache.ibatis.annotations.Mapper;

/** 采购发票明细（M77）：一行 = 一张到货单的本次开票额。 */
@Mapper
public interface PurchaseInvoiceItemMapper extends BaseMapper<PurchaseInvoiceItem> {
}
