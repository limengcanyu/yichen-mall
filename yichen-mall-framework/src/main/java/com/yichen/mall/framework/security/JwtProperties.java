package com.yichen.mall.framework.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT 配置项。生产环境务必通过环境变量注入独立密钥。
 */
@ConfigurationProperties(prefix = "yichen.mall.jwt")
public class JwtProperties {

    /** 签名密钥（HMAC-SHA256，长度需 ≥ 32 字节） */
    private String secret = "yichen-dev-secret-change-me-1234567890abcdefghij";

    /** 令牌有效期（分钟） */
    private long expireMinutes = 120;

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret;
    }

    public long getExpireMinutes() {
        return expireMinutes;
    }

    public void setExpireMinutes(long expireMinutes) {
        this.expireMinutes = expireMinutes;
    }
}
