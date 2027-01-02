package com.yichen.mall.framework.rbac.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 管理员—角色 Mapper（M91）。同样只物理删，理由见 {@link RbacRolePermissionMapper}。
 */
@Mapper
public interface RbacUserRoleMapper {

    /** 物理删该管理员的全部角色（整组覆盖时先清）。 */
    @Delete("DELETE FROM sys_user_role WHERE user_id = #{userId}")
    int deleteByUser(@Param("userId") Long userId);

    /** 物理删该角色下的全部绑定（删角色时先解绑校验通过再调）。 */
    @Delete("DELETE FROM sys_user_role WHERE role_id = #{roleId}")
    int deleteByRole(@Param("roleId") Long roleId);

    @Insert("INSERT INTO sys_user_role (tenant_id, user_id, role_id) "
            + "VALUES (#{tenantId}, #{userId}, #{roleId})")
    int insertOne(@Param("tenantId") Long tenantId, @Param("userId") Long userId,
                  @Param("roleId") Long roleId);

    @Select("SELECT role_id FROM sys_user_role WHERE user_id = #{userId} ORDER BY role_id")
    List<Long> roleIdsOf(@Param("userId") Long userId);

    @Select("SELECT COUNT(*) FROM sys_user_role WHERE role_id = #{roleId}")
    long countUsersOfRole(@Param("roleId") Long roleId);

    @Select("SELECT user_id FROM sys_user_role WHERE role_id = #{roleId} ORDER BY user_id")
    List<Long> userIdsOfRole(@Param("roleId") Long roleId);
}
