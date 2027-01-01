package com.yichen.mall.framework.tenant;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;

import java.util.function.Supplier;

/**
 * 租户上下文：单店部署默认租户 0；多租户时由登录 / 拦截器 / 定时任务写入当前租户。
 *
 * <p>MyBatis-Plus 的租户插件从这里取值，自动给 SQL 追加 `tenant_id = ?` 条件。
 * 必须在请求结束时调用 {@link #clear()}，避免线程池复用导致租户串号。
 *
 * <p>需要在无请求上下文的场景（登录、定时任务、新租户初始化）临时切换租户时，用
 * {@link #call(long, Supplier)} / {@link #run(long, Runnable)}：它们复原**进入前的值**而不是
 * 直接清空，因此支持嵌套——例如定时任务逐租户循环里再调用了某个也要切租户的服务。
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

    /** 在指定租户下执行并返回结果，结束后复原进入前的租户（可嵌套）。 */
    public static <T> T call(long tenantId, Supplier<T> action) {
        Long previous = HOLDER.get();
        HOLDER.set(tenantId);
        try {
            return action.get();
        } finally {
            restore(previous);
        }
    }

    /** 在指定租户下执行，结束后复原进入前的租户（可嵌套）。 */
    public static void run(long tenantId, Runnable action) {
        Long previous = HOLDER.get();
        HOLDER.set(tenantId);
        try {
            action.run();
        } finally {
            restore(previous);
        }
    }

    /**
     * 平台超管闸门：当前不是平台自营租户（`tid != 0`）即抛 403。
     *
     * <p>判定只有这一份——店铺管理、跨店看板、新租户初始化、全局定时任务的手动触发
     * 全部走这里，调用方只定制提示语。**业务代码不得自己写 {@code getTenantId() != DEFAULT_TENANT_ID}**
     * （契约 R1）：比较放在 {@code TenantContext} 里，规则 2 的扫描范围才不会蔓延到每个调用点。
     */
    public static void requirePlatformAdmin(String message) {
        if (getTenantId() != DEFAULT_TENANT_ID) {
            throw new BizException(ResultCode.FORBIDDEN.getCode(), message);
        }
    }

    private static void restore(Long previous) {
        if (previous == null) {
            HOLDER.remove();
        } else {
            HOLDER.set(previous);
        }
    }
}
