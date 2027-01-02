package com.yichen.mall.framework.rbac.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.framework.rbac.entity.SysRole;
import org.apache.ibatis.annotations.Mapper;

/**
 * 角色 Mapper（M91）：常规 CRUD 走 {@link BaseMapper}。
 *
 * <p>本表有 {@code deleted}，删除是逻辑删——但**不建带 deleted 的唯一键**，所以删掉同名角色
 * 再建不会撞键，唯一性由 Service 现查。
 */
@Mapper
public interface RbacRoleMapper extends BaseMapper<SysRole> {
}
