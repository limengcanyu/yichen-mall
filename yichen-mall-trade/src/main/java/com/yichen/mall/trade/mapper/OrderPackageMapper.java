package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.OrderPackage;

/**
 * 订单包裹 Mapper：包裹只增不改，查询走订单详情聚合。
 */
public interface OrderPackageMapper extends BaseMapper<OrderPackage> {
}
