package com.yichen.mall.framework.tenant;

/**
 * 租户上下文：单店部署默认租户 0；未来接入多租户时，由登录/网关写入当前租户。
 *
 * <p>MyBatis-Plus 的租户插件从这里取值，自动给 SQL 追加 `tenant_id = ?` 条件。
 * 必须在请求结束时调用 {@link #clear()}，避免线程池复用导致租户串号。
 */
public final class TenantContext {

    /** 平台自营租户（demo 与单店部署的唯一租户）。 */
    public static final long DEFAULT_TENANT_ID = 0L;

    private static final ThreadLocal<Long> HOLDER = new ThreadLocal<>();

    private TenantContext() {
    }

    public static long getTenantId() {
        Long tenantId = HOLDER.get();
        return tenantId == null ? DEFAULT_TENANT_ID : tenantId;
    }

    public static void setTenantId(long tenantId) {
        HOLDER.set(tenantId);
    }

    public static void clear() {
        HOLDER.remove();
    }
}
