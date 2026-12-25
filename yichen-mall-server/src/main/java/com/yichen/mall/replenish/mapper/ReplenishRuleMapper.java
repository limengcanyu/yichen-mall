package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.ReplenishRule;
import org.apache.ibatis.annotations.Mapper;

/**
 * SKU 补货参数（M55）。只做基础 CRUD。
 */
@Mapper
public interface ReplenishRuleMapper extends BaseMapper<ReplenishRule> {
}
