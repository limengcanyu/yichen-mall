package com.yichen.mall.framework.config;

import com.yichen.mall.framework.security.AuthInterceptor;
import com.yichen.mall.framework.security.JwtUtil;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web MVC 配置：注册 JWT 鉴权拦截器并放行公开接口。
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    private final JwtUtil jwtUtil;

    public WebMvcConfig(JwtUtil jwtUtil) {
        this.jwtUtil = jwtUtil;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AuthInterceptor(jwtUtil))
                .addPathPatterns("/api/**")
                .excludePathPatterns(
                        "/api/auth/login",
                        "/api/ping",
                        "/api/payments/notify/**",
                        // 买家前台公开接口：游客会话 + 商品浏览（无需登录）
                        "/api/mall/guest",
                        "/api/mall/categories",
                        "/api/mall/banners",
                        "/api/mall/spus",
                        "/api/mall/spus/**",
                        "/api/mall/coupons",
                        // 会员注册与登录（改密码仍需令牌，故不整体放行 /api/member/auth/**）
                        "/api/member/auth/register",
                        "/api/member/auth/login");
    }
}
