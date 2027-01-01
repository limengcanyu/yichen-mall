package com.yichen.mall.framework.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yichen.mall.common.api.R;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.tenant.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;

/**
 * 幂等键拦截器（M90）：校验头、查/占位、回放或 409。
 *
 * <p>为什么是拦截器而不是切面或过滤器：
 *
 * <ul>
 *   <li>租户与登录态由 {@code AuthInterceptor} 在拦截器阶段写入，过滤器阶段为空；
 *   <li>回放要能改 HTTP 状态码与响应头，切面拿不到；
 *   <li>响应体的字节级回放由 {@link IdempotencyFilter} 包一层缓存的 wrapper 完成，本类只负责决策。
 * </ul>
 *
 * <p>注册顺序必须在 {@code AuthInterceptor} 之后（后注册后执行），否则拿不到 {@code userId} 与
 * {@code tenantId}。
 */
public class IdempotencyInterceptor implements HandlerInterceptor {

    /** 占位成功时把记录 id 与租户放进 request，供 {@link IdempotencyFilter} 收尾。 */
    public static final String ATTR_ID = IdempotencyInterceptor.class.getName() + ".id";

    public static final String ATTR_TENANT = IdempotencyInterceptor.class.getName() + ".tenantId";

    /** 响应头：是否回放。 */
    public static final String HEADER_REPLAYED = "Idempotent-Replayed";

    /** 响应头：处理中。 */
    public static final String HEADER_IN_FLIGHT = "Idempotent-In-Flight";

    /** 响应头：响应过大未缓存。 */
    public static final String HEADER_TRUNCATED = "Idempotent-Truncated";

    /** 请求头：幂等键。 */
    public static final String HEADER_KEY = "Idempotency-Key";

    private static final Logger log = LoggerFactory.getLogger(IdempotencyInterceptor.class);

    private final IdempotencyProperties properties;

    private final IdempotencyService idempotencyService;

    private final ObjectMapper objectMapper;

    public IdempotencyInterceptor(IdempotencyProperties properties, IdempotencyService idempotencyService,
            ObjectMapper objectMapper) {
        this.properties = properties;
        this.idempotencyService = idempotencyService;
        this.objectMapper = objectMapper;
    }

    /** 该请求是否需要走幂等（开关打开 + POST + 命中白名单）。过滤器与拦截器共用同一判据。 */
    public boolean appliesTo(String method, String path) {
        return IdempotencyKeys.appliesTo(properties, method, path);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if (!appliesTo(request.getMethod(), request.getRequestURI())) {
            return true;
        }
        String key = request.getHeader(HEADER_KEY);
        if (IdempotencyKeys.blank(key)) {
            return true;
        }
        String trimmed = key.trim();
        if (!IdempotencyKeys.validKey(trimmed)) {
            writeJson(response, HttpServletResponse.SC_BAD_REQUEST,
                    R.fail(ResultCode.PARAM_ERROR.getCode(),
                            "Idempotency-Key 必须是 16~64 位字母、数字、下划线或中划线"));
            return false;
        }

        long tenantId = TenantContext.getTenantId();
        Long userId = LoginContext.getUserId();
        long effectiveUserId = userId == null ? 0L : userId;
        String role = LoginContext.getRole() == null ? "GUEST" : LoginContext.getRole();
        String normalizedPath = IdempotencyKeys.normalizePath(request.getRequestURI());
        String fullPath = fullPath(request);
        String body = IdempotencyFilter.cachedBody(request);
        IdempotencyRequest idemRequest = new IdempotencyRequest(trimmed,
                IdempotencyKeys.keyHash(tenantId, effectiveUserId, normalizedPath, trimmed),
                IdempotencyKeys.requestHash(request.getMethod(), fullPath, body),
                request.getMethod(), normalizedPath, fullPath, tenantId, effectiveUserId, role);

        IdempotencyAcquire acquire;
        try {
            acquire = idempotencyService.tryAcquire(idemRequest);
        } catch (RuntimeException e) {
            // 旁路原则：幂等表挂了不能拖垮交易，放行本次请求（不占位也不回放）。
            log.warn("幂等键占位失败，放行本次请求 key={} path={}", trimmed, normalizedPath, e);
            return true;
        }

        switch (acquire.getResult()) {
            case ACQUIRED -> {
                request.setAttribute(ATTR_ID, acquire.getId());
                request.setAttribute(ATTR_TENANT, acquire.getTenantId());
                return true;
            }
            case REPLAY -> writeReplay(response, acquire);
            case IN_FLIGHT -> {
                response.setHeader(HEADER_IN_FLIGHT, "true");
                writeJson(response, HttpServletResponse.SC_CONFLICT,
                        R.fail(ResultCode.CONFLICT.getCode(), "同一幂等键的请求正在处理中，请稍后重试"));
                return false;
            }
            default -> writeJson(response, HttpServletResponse.SC_CONFLICT,
                    R.fail(ResultCode.CONFLICT.getCode(), "该幂等键已被不同的请求使用，请换一个新键"));
        }
        return false;
    }

    private void writeReplay(HttpServletResponse response, IdempotencyAcquire acquire) throws IOException {
        response.setHeader(HEADER_REPLAYED, "true");
        int status = acquire.getHttpStatus() == null ? HttpServletResponse.SC_OK : acquire.getHttpStatus();
        if (acquire.isTruncated() || acquire.getBody() == null) {
            response.setHeader(HEADER_TRUNCATED, "true");
            writeJson(response, status, R.fail(ResultCode.SUCCESS.getCode(), "成功（响应过大，未缓存）"));
            return;
        }
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE + ";charset=UTF-8");
        response.getWriter().write(acquire.getBody());
        response.getWriter().flush();
    }

    private void writeJson(HttpServletResponse response, int status, R<?> body) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE + ";charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(body));
        response.getWriter().flush();
    }

    private String fullPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String query = request.getQueryString();
        return query == null || query.isEmpty() ? uri : uri + "?" + query;
    }
}
