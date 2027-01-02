package com.yichen.mall.framework.rbac;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 权限点校验配置（M91）。
 *
 * <ul>
 *   <li>{@code enabled}：总开关。关闭后 {@code PermissionInterceptor} 直接放行，用于排障与应急。</li>
 *   <li>{@code cacheSeconds}：{@code 用户 → 权限点} 本地缓存秒数，{@code <= 0} 关闭缓存（每次查库）。</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "yichen.mall.rbac")
public class RbacProperties {

    private boolean enabled = true;

    private int cacheSeconds = 60;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getCacheSeconds() {
        return cacheSeconds;
    }

    public void setCacheSeconds(int cacheSeconds) {
        this.cacheSeconds = cacheSeconds;
    }
}
