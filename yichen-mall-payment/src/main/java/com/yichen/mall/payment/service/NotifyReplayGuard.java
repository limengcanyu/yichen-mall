package com.yichen.mall.payment.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 支付回调随机串去重（防重放）。
 *
 * <p>用 Redis {@code SETNX pay:notify:{channel}:{nonce}} 记录已处理的回调，TTL 10 分钟。
 * Redis 未注入（单测）或不可用时放行并告警：支付可用性优先，
 * 重放本身已被「签名 + 金额一致 + 支付单幂等」三重限制，不会造成重复扣库存。
 */
@Component
public class NotifyReplayGuard {

    private static final Logger log = LoggerFactory.getLogger(NotifyReplayGuard.class);
    private static final String KEY_PREFIX = "pay:notify:";
    private static final Duration TTL = Duration.ofMinutes(10);

    private final ObjectProvider<StringRedisTemplate> redisProvider;

    public NotifyReplayGuard(ObjectProvider<StringRedisTemplate> redisProvider) {
        this.redisProvider = redisProvider;
    }

    /**
     * 登记回调随机串。
     *
     * @return true=首次出现；false=重复回调；Redis 不可用时返回 true
     */
    public boolean firstSeen(String channel, String nonce) {
        if (nonce == null || nonce.isBlank() || redisProvider == null) {
            return true;
        }
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return true;
        }
        try {
            Boolean ok = redis.opsForValue().setIfAbsent(KEY_PREFIX + channel + ":" + nonce, "1", TTL);
            return !Boolean.FALSE.equals(ok);
        } catch (RuntimeException e) {
            log.warn("支付回调去重失败，本次放行：nonce={}, err={}", nonce, e.toString());
            return true;
        }
    }
}
