package com.yichen.mall.framework.storage;

import com.yichen.mall.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 上传频控：限额内放行、超限 429、无登录态跳过、Redis 故障放行。
 */
class UploadThrottleTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private UploadThrottle throttle;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        throttle = new UploadThrottle(redisTemplate);
    }

    @Test
    void allowsUploadWithinLimit() {
        when(valueOps.increment(anyString())).thenReturn(1L);

        assertDoesNotThrow(() -> throttle.acquire(7L));
    }

    @Test
    void rejectsWhenLimitExceeded() {
        when(valueOps.increment(anyString())).thenReturn((long) UploadThrottle.MAX_UPLOADS_PER_HOUR + 1);

        BizException ex = assertThrows(BizException.class, () -> throttle.acquire(7L));

        assertEquals(429, ex.getCode());
    }

    @Test
    void skipsAnonymousRequest() {
        assertDoesNotThrow(() -> throttle.acquire(null));
    }

    @Test
    void passesWhenRedisIsDown() {
        when(valueOps.increment(anyString())).thenThrow(new RedisConnectionFailureException("down"));

        assertDoesNotThrow(() -> throttle.acquire(7L));
    }
}
