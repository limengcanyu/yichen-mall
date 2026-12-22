package com.yichen.mall.framework.security;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;


/**
 * 登录失败限流单测：阈值、锁定、清零、Redis 故障放行。
 */
@ExtendWith(MockitoExtension.class)
class LoginAttemptLimiterTest {

    /** 计数 key 带租户段（默认平台租户 0），不同店铺的同名账号互不锁定。 */
    private static final String KEY = "yichen:login:fail:0:admin:admin:1.2.3.4";

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private LoginAttemptLimiter limiter;

    @BeforeEach
    void setUp() {
        // successClearsCounter 只调 delete，不会触达 opsForValue，故放宽这条桩
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        limiter = new LoginAttemptLimiter(redisTemplate);
    }

    @Test
    void allowsLoginWhenNoFailureRecorded() {
        when(valueOperations.get(KEY)).thenReturn(null);

        assertDoesNotThrow(() -> limiter.checkAllowed("admin", "admin", "1.2.3.4"));
    }

    @Test
    void allowsLoginBelowThreshold() {
        when(valueOperations.get(KEY)).thenReturn("4");

        assertDoesNotThrow(() -> limiter.checkAllowed("admin", "admin", "1.2.3.4"));
    }

    @Test
    void blocksLoginAtThreshold() {
        when(valueOperations.get(KEY)).thenReturn("5");

        BizException ex = assertThrows(BizException.class,
                () -> limiter.checkAllowed("admin", "admin", "1.2.3.4"));
        assertEquals(429, ex.getCode());
    }

    @Test
    void failureIncrementsCounterAndRenewsWindow() {
        when(valueOperations.increment(KEY)).thenReturn(1L);

        limiter.onFailure("admin", "Admin", "1.2.3.4");

        verify(valueOperations).increment(KEY);
        verify(redisTemplate).expire(KEY, Duration.ofMinutes(15));
    }

    @Test
    void successClearsCounter() {
        limiter.onSuccess("admin", "admin", "1.2.3.4");

        verify(redisTemplate).delete(KEY);
    }

    @Test
    void blocksAreFailsafeWhenRedisUnavailable() {
        when(valueOperations.get(KEY)).thenThrow(new RedisConnectionFailureException("redis down"));

        assertDoesNotThrow(() -> limiter.checkAllowed("admin", "admin", "1.2.3.4"));
    }

    @Test
    void failureKeyCarriesCurrentTenant() {
        when(valueOperations.increment("yichen:login:fail:9:admin:admin:1.2.3.4")).thenReturn(1L);

        TenantContext.run(9L, () -> limiter.onFailure("admin", "admin", "1.2.3.4"));

        verify(valueOperations).increment("yichen:login:fail:9:admin:admin:1.2.3.4");
        verify(redisTemplate).expire("yichen:login:fail:9:admin:admin:1.2.3.4", Duration.ofMinutes(15));
    }

    @Test
    void failureCountingSwallowsRedisErrors() {
        when(valueOperations.increment(KEY)).thenThrow(new RedisConnectionFailureException("redis down"));

        assertDoesNotThrow(() -> limiter.onFailure("admin", "admin", "1.2.3.4"));
        verify(redisTemplate, never()).expire(any(), any(Duration.class));
    }
}
