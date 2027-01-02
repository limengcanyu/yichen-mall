package com.yichen.mall.framework.rbac;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.framework.rbac.service.RbacService;
import com.yichen.mall.framework.security.LoginContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 权限点拦截器（M91）：必须注册在 {@code AuthInterceptor} 之后（那时 {@link LoginContext} 才有值）。
 *
 * <p>判定顺序：开关关闭 → 放行；无权限点要求（非管理端 / 白名单）→ 放行；超管 → 放行；
 * 其余按 {@link RbacService#allowed} 判定。表查询异常时 <b>fail-open 放行</b>（与 M90 幂等一致：
 * 辅助设施故障不能把管理端整体锁死），但只 warn 不吞异常现场。
 */
public class PermissionInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(PermissionInterceptor.class);

    private final RbacProperties properties;
    private final RbacService rbacService;
    private final ObjectMapper objectMapper;

    public PermissionInterceptor(RbacProperties properties, RbacService rbacService,
            ObjectMapper objectMapper) {
        this.properties = properties;
        this.rbacService = rbacService;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        if (!properties.isEnabled()) {
            return true;
        }
        String perm = PermissionRules.of(request.getMethod(), request.getRequestURI());
        if (perm == null) {
            return true;
        }
        Long userId = LoginContext.getUserId();
        boolean allowed;
        try {
            allowed = rbacService.allowed(userId, perm);
        } catch (RuntimeException e) {
            log.warn("权限点校验失败，放行本次请求 userId={} perm={} uri={}", userId, perm,
                    request.getRequestURI(), e);
            return true;
        }
        if (allowed) {
            return true;
        }
        reject(response, perm);
        return false;
    }

    private void reject(HttpServletResponse response, String perm) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", ResultCode.FORBIDDEN.getCode());
        body.put("msg", "无权执行「" + PermCodes.nameOf(perm) + "」（" + perm + "），请联系店铺管理员分配权限");
        body.put("data", null);
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
