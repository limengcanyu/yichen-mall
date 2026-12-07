package com.yichen.mall.system.dto;

/**
 * 登录响应：JWT 令牌与有效期（分钟）。
 */
public class LoginResponse {

    private String accessToken;

    private long expireMinutes;

    public LoginResponse(String accessToken, long expireMinutes) {
        this.accessToken = accessToken;
        this.expireMinutes = expireMinutes;
    }

    public String getAccessToken() {
        return accessToken;
    }

    public void setAccessToken(String accessToken) {
        this.accessToken = accessToken;
    }

    public long getExpireMinutes() {
        return expireMinutes;
    }

    public void setExpireMinutes(long expireMinutes) {
        this.expireMinutes = expireMinutes;
    }
}
