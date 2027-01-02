package com.yichen.mall.framework.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yichen.mall.framework.idempotency.IdempotencyInterceptor;
import com.yichen.mall.framework.idempotency.IdempotencyProperties;
import com.yichen.mall.framework.idempotency.IdempotencyService;
import com.yichen.mall.framework.rbac.PermissionInterceptor;
import com.yichen.mall.framework.rbac.RbacProperties;
import com.yichen.mall.framework.rbac.service.RbacService;
import com.yichen.mall.framework.security.AuthInterceptor;
import com.yichen.mall.framework.security.JwtUtil;
import com.yichen.mall.framework.security.OptionalAuthInterceptor;
import com.yichen.mall.framework.tenant.TenantDirectory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web MVC 配置：注册 JWT 鉴权拦截器并放行公开接口。
 *
 * <p>公开接口额外挂 {@link OptionalAuthInterceptor}：带令牌就解析出身份（领券中心据此返回
 * 「是否已领」），不带令牌照常放行。两者路径集合互斥，公开接口不会因此获得受保护能力。
 *
 * <p>M90 的 {@link IdempotencyInterceptor} 必须**后注册**（后注册后执行），这样 preHandle 时
 * {@code TenantContext} 与 {@code LoginContext} 已由 {@code AuthInterceptor} 写入。
 */
@Configuration
@EnableConfigurationProperties({IdempotencyProperties.class, RbacProperties.class})
public class WebMvcConfig implements WebMvcConfigurer {

    /** 公开接口：游客可访问，未登录也返回数据。 */
    private static final String[] PUBLIC_PATHS = {
            "/api/auth/login",
            "/api/ping",
            "/api/payments/notify/**",
            // 买家前台公开接口：游客会话 + 商品浏览 + 领券中心（无需登录）
            "/api/mall/guest",
            "/api/mall/categories",
            "/api/mall/banners",
            "/api/mall/spus",
            "/api/mall/spus/**",
            "/api/mall/coupons",
            // 售后原因字典（M28）：买家申请前要下拉，游客也得能取
            "/api/mall/refund-reasons",
            // 满减活动（M30）：首页/详情角标与结算页提示，游客也要能看
            "/api/mall/promotions",
            // 限时折扣（M31）：首页横条、详情促销价与倒计时，游客也要能看
            "/api/mall/flash-sales",
            // 会员等级权益（M32）：H5 会员权益展示，游客也要能看
            "/api/mall/member-levels",
            // 评价奖励提示（M33）：评价页顶部文案，游客也要能看
            "/api/mall/comment-reward",
            // 签到规则提示（M34）：签到页规则文案，游客也要能看
            "/api/mall/sign-in/rule",
            // 积分兑券列表（M35）：兑换页展示，游客也要能看（兑换本身仍需会员）
            "/api/mall/point-exchanges",
            // 店铺信息（M39，M42 收敛）：按编码查店名，公开只出 code/name/platform，到期与停用统一 400
            "/api/mall/tenant",
            // 启用店铺列表（M40）：买家侧选店弹层，只出 code/name/platform
            "/api/mall/tenants",
            // 结算试算（M29）：游客也要看运费与包邮文案；内部仍按会话里的 userId 取购物车数量
            "/api/orders/estimate",
            // 会员注册与登录（改密码仍需令牌，故不整体放行 /api/member/auth/**）
            "/api/member/auth/register",
            "/api/member/auth/login",
    };

    private final JwtUtil jwtUtil;
    private final TenantDirectory tenantDirectory;
    private final IdempotencyProperties idempotencyProperties;
    private final IdempotencyService idempotencyService;
    private final ObjectMapper objectMapper;
    private final RbacProperties rbacProperties;
    private final RbacService rbacService;

    public WebMvcConfig(JwtUtil jwtUtil, TenantDirectory tenantDirectory,
            IdempotencyProperties idempotencyProperties, IdempotencyService idempotencyService,
            ObjectMapper objectMapper, RbacProperties rbacProperties, RbacService rbacService) {
        this.jwtUtil = jwtUtil;
        this.tenantDirectory = tenantDirectory;
        this.idempotencyProperties = idempotencyProperties;
        this.idempotencyService = idempotencyService;
        this.objectMapper = objectMapper;
        this.rbacProperties = rbacProperties;
        this.rbacService = rbacService;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AuthInterceptor(jwtUtil))
                .addPathPatterns("/api/**")
                .excludePathPatterns(PUBLIC_PATHS);
        registry.addInterceptor(new OptionalAuthInterceptor(jwtUtil, tenantDirectory))
                .addPathPatterns(PUBLIC_PATHS);
        // M90：写接口幂等键，必须在 AuthInterceptor 之后（依赖 TenantContext / LoginContext）
        registry.addInterceptor(
                        new IdempotencyInterceptor(idempotencyProperties, idempotencyService, objectMapper))
                .addPathPatterns("/api/**");
        // M91：权限点校验，最后注册（依赖 AuthInterceptor 写好的 LoginContext）
        registry.addInterceptor(
                        new PermissionInterceptor(rbacProperties, rbacService, objectMapper))
                .addPathPatterns("/api/**");
    }
}
