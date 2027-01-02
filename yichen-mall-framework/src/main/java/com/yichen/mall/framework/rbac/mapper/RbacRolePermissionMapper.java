package com.yichen.mall.framework.rbac.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 角色—权限点 Mapper（M91）。
 *
 * <p>本表**不做逻辑删除**：整组覆盖时先物理删旧行再插新行。删除必须走下面的 {@code @Delete}，
 * 不能用 {@code delete(wrapper)}——全局 {@code logic-delete-field: deleted} 会把它改写成
 * {@code UPDATE ... SET deleted = 1}，行留在表里还会撞 {@code uk_role_perm}（M90 踩过同款坑）。
 */
@Mapper
public interface RbacRolePermissionMapper {

    /** 物理删该角色的全部权限点。 */
    @Delete("DELETE FROM sys_role_permission WHERE role_id = #{roleId}")
    int deleteByRole(@Param("roleId") Long roleId);

    @Insert("INSERT INTO sys_role_permission (tenant_id, role_id, perm_code) "
            + "VALUES (#{tenantId}, #{roleId}, #{permCode})")
    int insertOne(@Param("tenantId") Long tenantId, @Param("roleId") Long roleId,
                  @Param("permCode") String permCode);

    @Select("SELECT perm_code FROM sys_role_permission WHERE role_id = #{roleId} ORDER BY perm_code")
    List<String> codesOfRole(@Param("roleId") Long roleId);

    @Select("SELECT COUNT(*) FROM sys_role_permission WHERE role_id = #{roleId}")
    long countOfRole(@Param("roleId") Long roleId);
}
