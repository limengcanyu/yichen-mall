package com.yichen.mall.framework.security;

/**
 * 当前登录用户上下文（请求级 ThreadLocal）。
 */
public final class LoginContext {

    private static final ThreadLocal<LoginUser> HOLDER = new ThreadLocal<>();

    private LoginContext() {
    }

    public static void set(LoginUser user) {
        HOLDER.set(user);
    }

    public static LoginUser get() {
        return HOLDER.get();
    }

    public static Long getUserId() {
        LoginUser user = HOLDER.get();
        return user == null ? null : user.userId();
    }

    public static String getRole() {
        LoginUser user = HOLDER.get();
        return user == null ? null : user.role();
    }

    public static void clear() {
        HOLDER.remove();
    }

    /** ADMIN（管理端）/ MEMBER（注册会员）/ GUEST（买家游客）。 */
    public record LoginUser(Long userId, String username, String role) {
    }
}
