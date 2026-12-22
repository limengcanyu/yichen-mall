package com.yichen.mall.framework.security;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.framework.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;

/**
 * 登录失败限流：按「场景 + 账号 + IP」维度计数，连续失败 5 次锁定 15 分钟，成功即清零。
 *
 * <p>计数落在 Redis，多实例共享；Redis 故障时放行（可用性优先），登录本身仍要校验密码。
 */
@Component
public class LoginAttemptLimiter {

    private static final Logger log = LoggerFactory.getLogger(LoginAttemptLimiter.class);

    /** 允许的连续失败次数。 */
    public static final int MAX_FAILURES = 5;
    /** 计数窗口 / 锁定时长。 */
    public static final Duration LOCK_DURATION = Duration.ofMinutes(15);
    private static final String KEY_PREFIX = "yichen:login:fail:";

    private final StringRedisTemplate redisTemplate;

    public LoginAttemptLimiter(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * 登录前检查是否已被锁定，已锁定直接拒绝。
     *
     * @param scope   admin / member，避免两端账号计数互相污染
     * @param account 用户名或手机号
     * @param ip      客户端 IP
     */
    public void checkAllowed(String scope, String account, String ip) {
        try {
            String value = redisTemplate.opsForValue().get(key(scope, account, ip));
            if (value != null && parseCount(value) >= MAX_FAILURES) {
                throw new BizException(ResultCode.TOO_MANY_REQUESTS.getCode(),
                        "登录失败次数过多，请 15 分钟后再试");
            }
        } catch (DataAccessException e) {
            log.warn("登录限流检查失败，放行本次登录：{}", e.getMessage());
        }
    }

    /** 记录一次失败（首次失败时设置 15 分钟过期，后续失败顺延窗口）。 */
    public void onFailure(String scope, String account, String ip) {
        String key = key(scope, account, ip);
        try {
            Long count = redisTemplate.opsForValue().increment(key);
            redisTemplate.expire(key, LOCK_DURATION);
            log.debug("登录失败计数 {}={} ", key, count);
        } catch (DataAccessException e) {
            log.warn("登录失败计数写入失败：{}", e.getMessage());
        }
    }

    /** 登录成功后清除计数。 */
    public void onSuccess(String scope, String account, String ip) {
        try {
            redisTemplate.delete(key(scope, account, ip));
        } catch (DataAccessException e) {
            log.warn("登录失败计数清理失败：{}", e.getMessage());
        }
    }

    /**
     * 账号做小写归一，避免大小写变体绕过计数；租户段必须在最前，
     * 否则不同店铺的 {@code admin} 会互相锁定。
     */
    private String key(String scope, String account, String ip) {
        return KEY_PREFIX + TenantContext.getTenantId() + ':' + scope + ':'
                + account.toLowerCase(Locale.ROOT) + ':' + ip;
    }

    private long parseCount(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
