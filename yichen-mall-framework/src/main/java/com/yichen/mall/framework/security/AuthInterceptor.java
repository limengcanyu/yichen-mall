package com.yichen.mall.framework.security;

import com.yichen.mall.common.api.ResultCode;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;

/**
 * 登录鉴权拦截器：校验 Authorization: Bearer <JWT>，成功后写入 {@link LoginContext}。
 */
public class AuthInterceptor implements HandlerInterceptor {

    private static final String HEADER = "Authorization";
    private static final String PREFIX = "Bearer ";
    private static final String BODY_401 = "{\"code\":401,\"msg\":\"" + ResultCode.UNAUTHORIZED.getMsg()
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
            return reject(response);
        }
        Claims claims;
        try {
            claims = jwtUtil.parse(auth.substring(PREFIX.length()));
        } catch (JwtException e) {
            return reject(response);
        }
        LoginContext.set(new LoginContext.LoginUser(
                Long.valueOf(claims.getSubject()),
                String.valueOf(claims.get("username"))));
        return true;
    }

    private boolean reject(HttpServletResponse response) throws Exception {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        response.getOutputStream().write(BODY_401.getBytes(StandardCharsets.UTF_8));
        return false;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception ex) {
        LoginContext.clear();
    }
}
