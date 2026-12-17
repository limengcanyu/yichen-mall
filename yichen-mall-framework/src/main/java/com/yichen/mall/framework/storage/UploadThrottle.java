package com.yichen.mall.framework.storage;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 上传频控：按「用户 + 小时」计数，默认每小时 60 次。
 *
 * <p>计数落在 Redis，多实例共享；Redis 故障时放行（可用性优先），
 * 文件本身仍要过类型、大小与魔数校验。
 */
@Component
public class UploadThrottle {

    private static final Logger log = LoggerFactory.getLogger(UploadThrottle.class);

    /** 每用户每小时允许的上传次数。 */
    public static final int MAX_UPLOADS_PER_HOUR = 60;
    private static final Duration WINDOW = Duration.ofHours(1);
    private static final String KEY_PREFIX = "yichen:upload:";
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("yyyyMMddHH");

    private final StringRedisTemplate redisTemplate;

    public UploadThrottle(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * 计数并校验；超限直接拒绝。
     *
     * @param userId 当前登录用户 ID（游客为负数）
     */
    public void acquire(Long userId) {
        if (userId == null) {
            return;
        }
        String key = KEY_PREFIX + userId + ':' + LocalDateTime.now().format(HOUR);
        try {
            Long count = redisTemplate.opsForValue().increment(key);
            redisTemplate.expire(key, WINDOW);
            if (count != null && count > MAX_UPLOADS_PER_HOUR) {
                throw new BizException(ResultCode.TOO_MANY_REQUESTS.getCode(),
                        "上传过于频繁，每小时最多 " + MAX_UPLOADS_PER_HOUR + " 张，请稍后再试");
            }
        } catch (DataAccessException e) {
            log.warn("上传频控计数失败，放行本次上传：{}", e.getMessage());
        }
    }
}
