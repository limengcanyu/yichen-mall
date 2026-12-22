package com.yichen.mall.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.system.entity.SysTenant;

/**
 * 租户（店铺）Mapper。`sys_tenant` 在租户插件忽略表里，查询不带 tenant_id 条件。
 */
public interface SysTenantMapper extends BaseMapper<SysTenant> {
}
