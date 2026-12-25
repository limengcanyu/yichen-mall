package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.ReplenishOrder;
import org.apache.ibatis.annotations.Mapper;

/**
 * 补货单（M55）。只做基础 CRUD；状态流转用 {@code ReplenishService} 里的条件更新，
 * 不用 {@code updateById} 整行覆盖（会丢状态）。
 */
@Mapper
public interface ReplenishOrderMapper extends BaseMapper<ReplenishOrder> {
}
