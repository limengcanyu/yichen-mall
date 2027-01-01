package com.yichen.mall.framework.idempotency;

/**
 * 一次幂等尝试的入参（M90）：由拦截器从请求里取好后交给 {@link IdempotencyService}。
 *
 * @param idemKey     客户端原始键（已校验过格式）
 * @param keyHash     {@code SHA-256(tenant|userId|归一化路径|键)}
 * @param requestHash {@code SHA-256(方法|完整路径|请求体)}
 * @param method      HTTP 方法
 * @param path        归一化路径
 * @param fullPath    完整路径（含 query，仅入 hash）
 * @param tenantId    当前租户
 * @param userId      会员 / 游客 / 管理员 id
 * @param role        ADMIN / MEMBER / GUEST
 */
public record IdempotencyRequest(
        String idemKey,
        String keyHash,
        String requestHash,
        String method,
        String path,
        String fullPath,
        long tenantId,
        long userId,
        String role) {}
