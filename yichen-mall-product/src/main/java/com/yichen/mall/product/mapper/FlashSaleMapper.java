package com.yichen.mall.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.product.entity.FlashSale;

/**
 * 限时折扣活动 Mapper。生效判定在服务层：启用 + 时间窗。
 */
public interface FlashSaleMapper extends BaseMapper<FlashSale> {
}
