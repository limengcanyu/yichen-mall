package com.yichen.mall.system.dto;

/**
 * 登录响应：JWT 令牌、有效期（分钟）与所属店铺。
 */
public class LoginResponse {

    private String accessToken;

    private long expireMinutes;

    private Tenant tenant;

    public LoginResponse(String accessToken, long expireMinutes) {
        this(accessToken, expireMinutes, null);
    }

    public LoginResponse(String accessToken, long expireMinutes, Tenant tenant) {
        this.accessToken = accessToken;
        this.expireMinutes = expireMinutes;
        this.tenant = tenant;
    }

    public Tenant getTenant() {
        return tenant;
    }

    public void setTenant(Tenant tenant) {
        this.tenant = tenant;
    }

    /** 登录后前端顶栏展示用：平台自营 {@code id = 0}。 */
    public static class Tenant {

        private long id;

        private String code;

        private String name;

        public Tenant(long id, String code, String name) {
            this.id = id;
            this.code = code;
            this.name = name;
        }

        public long getId() {
            return id;
        }

        public void setId(long id) {
            this.id = id;
        }

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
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
