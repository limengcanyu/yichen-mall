package com.yichen.mall.framework.rbac.mapper;

import com.yichen.mall.framework.rbac.entity.AdminUserRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 管理端账号投影查询（M91）。
 *
 * <p>只读 {@code sys_user} 的四列，不带密码；tenant 条件由租户插件自动追加。framework 不能依赖
 * system 模块的 {@code SysUser}，所以这里自带注解 SQL。
 */
@Mapper
public interface RbacAdminUserMapper {

    @Select("SELECT id, username, nickname, super_admin, status FROM sys_user "
            + "WHERE id = #{id} AND deleted = 0")
    AdminUserRow basicOf(@Param("id") Long id);

    @Select("SELECT id, username, nickname, super_admin, status FROM sys_user "
            + "WHERE deleted = 0 ORDER BY id")
    List<AdminUserRow> listAll();
}
