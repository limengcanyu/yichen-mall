package com.yichen.mall.framework.security;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.framework.tenant.TenantContext;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;

/**
 * 登录鉴权拦截器：校验 Authorization: Bearer &lt;JWT&gt;，成功后写入 {@link LoginContext}。
 *
 * <p>角色隔离：
 * <ul>
 *   <li>{@code /api/admin/**} 仅 ADMIN（管理端）</li>
 *   <li>{@code /api/member/**} 仅 MEMBER（注册会员，地址簿/资料）</li>
 *   <li>{@code /api/auth/**}（登录之外）仅 ADMIN，避免会员/游客触碰管理端账号</li>
 *   <li>购物车/订单/支付 ADMIN、MEMBER、GUEST 均可访问，各自用 userId 隔离数据</li>
 * </ul>
 * 游客令牌（GUEST）访问管理端或会员接口一律 403，避免越权。
 */
public class AuthInterceptor implements HandlerInterceptor {

    private static final String HEADER = "Authorization";
    private static final String PREFIX = "Bearer ";
    private static final String ADMIN_PREFIX = "/api/admin/";
    private static final String MEMBER_PREFIX = "/api/member/";
    private static final String AUTH_PREFIX = "/api/auth/";
    private static final String ROLE_ADMIN = "ADMIN";
    private static final String ROLE_MEMBER = "MEMBER";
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
        // 安全降级：缺少 role 声明的令牌一律拒绝（视为无效身份）。
        // 早期「无 role 默认 ADMIN」是权限提升隐患；现所有签发点均写入 role，
        // 且令牌仅 2 小时有效，存量旧令牌早已过期，拒绝不影响正常用户。
        Object rawRole = claims.get("role");
        if (rawRole == null) {
            return reject(response, HttpServletResponse.SC_UNAUTHORIZED, BODY_401);
        }
        String role = String.valueOf(rawRole);
        String uri = request.getRequestURI();
        if (uri.startsWith(ADMIN_PREFIX) && !ROLE_ADMIN.equals(role)) {
            return reject(response, HttpServletResponse.SC_FORBIDDEN, BODY_403);
        }
        if (uri.startsWith(MEMBER_PREFIX) && !ROLE_MEMBER.equals(role)) {
            return reject(response, HttpServletResponse.SC_FORBIDDEN, BODY_403);
        }
        if (uri.startsWith(AUTH_PREFIX) && !ROLE_ADMIN.equals(role)) {
            return reject(response, HttpServletResponse.SC_FORBIDDEN, BODY_403);
        }
        if (!ROLE_ADMIN.equals(role) && !ROLE_MEMBER.equals(role) && !ROLE_GUEST.equals(role)) {
            return reject(response, HttpServletResponse.SC_FORBIDDEN, BODY_403);
        }
        LoginContext.set(new LoginContext.LoginUser(
                Long.valueOf(claims.getSubject()),
                String.valueOf(claims.get("username")),
                role));
        // 租户随令牌走：后续所有 Mapper 的 tenant_id 条件都由租户插件取这个值
        TenantContext.setTenantId(JwtUtil.tenantOf(claims));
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
        // 线程池复用，必须清理，否则下一个请求可能落到上一个租户
        TenantContext.clear();
    }
}
