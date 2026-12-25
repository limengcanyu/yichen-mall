package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.PurchaseReturnItem;
import org.apache.ibatis.annotations.Mapper;

/**
 * 采购退货明细（M59）。退货单建好后明细不再修改（取消时整单一起失效）。
 */
@Mapper
public interface PurchaseReturnItemMapper extends BaseMapper<PurchaseReturnItem> {
}
