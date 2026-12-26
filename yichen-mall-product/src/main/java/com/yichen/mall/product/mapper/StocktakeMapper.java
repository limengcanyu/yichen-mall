package com.yichen.mall.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.product.entity.Stocktake;

/**
 * 库存盘点单 Mapper（M62）。状态流转一律走服务层条件 UPDATE，不在这里提供整行覆盖入口。
 */
public interface StocktakeMapper extends BaseMapper<Stocktake> {
}
