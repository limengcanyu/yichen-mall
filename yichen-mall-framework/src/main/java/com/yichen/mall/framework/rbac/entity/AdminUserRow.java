package com.yichen.mall.framework.rbac.entity;

/**
 * 管理端账号的轻量投影（M91）：只取权限判定与「管理员列表」需要的列。
 *
 * <p>不引入 system 模块的 {@code SysUser}——framework 不能反向依赖 system（依赖方向
 * server → system → framework），所以这里自带一份最小视图。租户条件由 MyBatis-Plus 租户插件
 * 对注解 SQL 自动追加。
 */
public class AdminUserRow {

    private Long id;

    private String username;

    private String nickname;

    /** 1 跳过权限点校验。 */
    private Integer superAdmin;

    /** 1 启用 0 禁用。 */
    private Integer status;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getNickname() {
        return nickname;
    }

    public void setNickname(String nickname) {
        this.nickname = nickname;
    }

    public Integer getSuperAdmin() {
        return superAdmin;
    }

    public void setSuperAdmin(Integer superAdmin) {
        this.superAdmin = superAdmin;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    /** 超管判定集中在这一处，避免各处写 {@code == 1}。 */
    public boolean isSuper() {
        return superAdmin != null && superAdmin == 1;
    }

    public boolean isActive() {
        return status != null && status == 1;
    }
}
