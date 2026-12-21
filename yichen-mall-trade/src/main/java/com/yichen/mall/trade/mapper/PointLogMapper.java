package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.PointLog;

/**
 * 积分流水 Mapper（M32）：只增不改，查询走 BaseMapper + LambdaQueryWrapper。
 */
public interface PointLogMapper extends BaseMapper<PointLog> {
}
