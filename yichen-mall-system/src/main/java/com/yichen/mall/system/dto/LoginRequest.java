package com.yichen.mall.system.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 登录请求。
 *
 * <p>{@code tenantCode} 可选：多店铺部署时填店铺编码（如 {@code demo2}），不填按平台自营
 * （{@code plat}）登录，单店部署无需感知。
 */
public class LoginRequest {

    @NotBlank(message = "用户名不能为空")
    private String username;

    @NotBlank(message = "密码不能为空")
    private String password;

    @Size(max = 32, message = "店铺编码过长")
    @Pattern(regexp = "^[A-Za-z0-9_-]*$", message = "店铺编码只能包含字母、数字、下划线与短横线")
    private String tenantCode;

    public String getTenantCode() {
        return tenantCode;
    }

    public void setTenantCode(String tenantCode) {
        this.tenantCode = tenantCode;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }
}
