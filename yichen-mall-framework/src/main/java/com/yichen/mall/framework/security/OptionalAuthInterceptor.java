package com.yichen.mall.framework.security;

import com.yichen.mall.framework.tenant.TenantContext;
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
 */
public class OptionalAuthInterceptor implements HandlerInterceptor {

    private static final String HEADER = "Authorization";
    private static final String PREFIX = "Bearer ";

    private final JwtUtil jwtUtil;

    public OptionalAuthInterceptor(JwtUtil jwtUtil) {
        this.jwtUtil = jwtUtil;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String auth = request.getHeader(HEADER);
        if (auth == null || !auth.startsWith(PREFIX)) {
            return true;
        }
        Claims claims;
        try {
            claims = jwtUtil.parse(auth.substring(PREFIX.length()));
        } catch (JwtException | IllegalArgumentException e) {
            return true;
        }
        Object rawRole = claims.get("role");
        if (rawRole == null || claims.getSubject() == null) {
            return true;
        }
        LoginContext.set(new LoginContext.LoginUser(
                Long.valueOf(claims.getSubject()),
                String.valueOf(claims.get("username")),
                String.valueOf(rawRole)));
        TenantContext.setTenantId(JwtUtil.tenantOf(claims));
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception ex) {
        LoginContext.clear();
        TenantContext.clear();
    }
}
