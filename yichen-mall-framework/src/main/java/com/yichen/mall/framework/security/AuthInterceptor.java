package com.yichen.mall.framework.security;

import com.yichen.mall.common.api.ResultCode;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;

/**
 * 登录鉴权拦截器：校验 Authorization: Bearer &lt;JWT&gt;，成功后写入 {@link LoginContext}。
 *
 * <p>角色隔离：{@code /api/admin/**} 仅允许 ADMIN（管理端）访问，
 * 买家游客令牌（GUEST）访问管理接口一律 403，避免越权操作商品/分类/订单。
 * 其余需登录接口（购物车/订单/支付）ADMIN 与 GUEST 均可访问，各自用 userId 隔离数据。
 */
public class AuthInterceptor implements HandlerInterceptor {

    private static final String HEADER = "Authorization";
    private static final String PREFIX = "Bearer ";
    private static final String ADMIN_PREFIX = "/api/admin/";
    private static final String ROLE_ADMIN = "ADMIN";
    private static final String ROLE_GUEST = "GUEST";
    private static final String BODY_401 = "{\"code\":401,\"msg\":\"" + ResultCode.UNAUTHORIZED.getMsg()
            + "\",\"data\":null}";
    private static final String BODY_403 = "{\"code\":403,\"msg\":\"" + ResultCode.FORBIDDEN.getMsg()
            + "\",\"data\":null}";

    private final JwtUtil jwtUtil;

    public AuthInterceptor(JwtUtil jwtUtil) {
        this.jwtUtil = jwtUtil;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        String auth = request.getHeader(HEADER);
        if (auth == null || !auth.startsWith(PREFIX)) {
            return reject(response, HttpServletResponse.SC_UNAUTHORIZED, BODY_401);
        }
        Claims claims;
        try {
            claims = jwtUtil.parse(auth.substring(PREFIX.length()));
        } catch (JwtException e) {
            return reject(response, HttpServletResponse.SC_UNAUTHORIZED, BODY_401);
        }
        // 兼容早期未写入 role 声明的令牌：一律按管理端处理
        Object rawRole = claims.get("role");
        String role = rawRole == null ? ROLE_ADMIN : String.valueOf(rawRole);
        if (request.getRequestURI().startsWith(ADMIN_PREFIX) && !ROLE_ADMIN.equals(role)) {
            return reject(response, HttpServletResponse.SC_FORBIDDEN, BODY_403);
        }
        if (!ROLE_ADMIN.equals(role) && !ROLE_GUEST.equals(role)) {
            return reject(response, HttpServletResponse.SC_FORBIDDEN, BODY_403);
        }
        LoginContext.set(new LoginContext.LoginUser(
                Long.valueOf(claims.getSubject()),
                String.valueOf(claims.get("username")),
                role));
        return true;
    }

    private boolean reject(HttpServletResponse response, int status, String body) throws Exception {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
        return false;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception ex) {
        LoginContext.clear();
    }
}
