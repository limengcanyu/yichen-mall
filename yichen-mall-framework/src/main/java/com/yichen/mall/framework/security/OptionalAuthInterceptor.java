package com.yichen.mall.framework.security;

import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.framework.tenant.TenantDirectory;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 公开接口的「可选登录」拦截器：带了合法令牌就写入 {@link LoginContext}，没带或令牌无效则放行。
 *
 * <p>用于 {@code /api/mall/**} 这类既允许游客访问、又要在登录后返回个性化字段的接口
 * （如领券中心的 {@code claimed}）。与 {@link AuthInterceptor} 的路径集合互斥：
 * 公开路径只走本拦截器，不会因此放宽受保护接口的鉴权。
 *
 * <p>租户来源（M40）：令牌里的 {@code tid} 优先——它是登录时确定的事实，不允许被请求头改写，
 * 否则等于跨店越权；只有在没有可用令牌（游客、令牌过期或非法）时才读 {@code X-Tenant-Code}，
 * 并经 {@link TenantDirectory#requireEnabled} 校验（店铺不存在或已停用直接报错，
 * 不当成平台自营静默放行）。两者都没有时按平台自营（0）。
 */
public class OptionalAuthInterceptor implements HandlerInterceptor {

    /** 买家侧选店请求头：值为店铺编码，大小写不敏感，空值等价平台自营。 */
    public static final String TENANT_HEADER = "X-Tenant-Code";

    private static final String HEADER = "Authorization";
    private static final String PREFIX = "Bearer ";

    private final JwtUtil jwtUtil;
    private final TenantDirectory tenantDirectory;

    public OptionalAuthInterceptor(JwtUtil jwtUtil, TenantDirectory tenantDirectory) {
        this.jwtUtil = jwtUtil;
        this.tenantDirectory = tenantDirectory;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (applyToken(request)) {
            return true;
        }
        applyTenantHeader(request);
        return true;
    }

    /** 令牌可用则写入身份与租户并返回 {@code true}；没带或不可解析返回 {@code false}。 */
    private boolean applyToken(HttpServletRequest request) {
        String auth = request.getHeader(HEADER);
        if (auth == null || !auth.startsWith(PREFIX)) {
            return false;
        }
        Claims claims;
        try {
            claims = jwtUtil.parse(auth.substring(PREFIX.length()));
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
        Object rawRole = claims.get("role");
        if (rawRole == null || claims.getSubject() == null) {
            return false;
        }
        LoginContext.set(new LoginContext.LoginUser(
                Long.valueOf(claims.getSubject()),
                String.valueOf(claims.get("username")),
                String.valueOf(rawRole)));
        TenantContext.setTenantId(JwtUtil.tenantOf(claims));
        return true;
    }

    /** 无令牌时的店铺来源：请求头指向启用店铺则切换租户，为空或 plat 保持默认。 */
    private void applyTenantHeader(HttpServletRequest request) {
        String code = request.getHeader(TENANT_HEADER);
        if (code == null || code.isBlank() || TenantDirectory.PLATFORM_CODE.equalsIgnoreCase(code.trim())) {
            return;
        }
        TenantContext.setTenantId(tenantDirectory.requireEnabled(code).id());
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception ex) {
        LoginContext.clear();
        TenantContext.clear();
    }
}
