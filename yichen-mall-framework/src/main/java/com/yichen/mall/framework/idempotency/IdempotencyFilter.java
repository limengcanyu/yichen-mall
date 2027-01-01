package com.yichen.mall.framework.idempotency;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 幂等键过滤器（M90）：包装请求/响应并负责收尾落库。
 *
 * <p>为什么收尾必须在这里：字节级回放要拿到**实际写出去的响应字节**与 HTTP 状态码，这只有缓存 wrapper
 * 能提供；切面拿到的是返回对象，再序列化一次会改变字段顺序与 null 处理，就不是「原样回放」了。
 *
 * <p>只对白名单 POST 包装 wrapper，其它请求原样透传（省内存，也避免漏了 {@code copyBodyToResponse}
 * 把响应吞掉）。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
public class IdempotencyFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyFilter.class);

    private final IdempotencyProperties properties;

    private final IdempotencyService idempotencyService;

    private final ObjectMapper objectMapper;

    public IdempotencyFilter(IdempotencyProperties properties, IdempotencyService idempotencyService,
            ObjectMapper objectMapper) {
        this.properties = properties;
        this.idempotencyService = idempotencyService;
        this.objectMapper = objectMapper;
    }

    /** 取请求体字符串；只有被本过滤器包装过的请求才有缓存（见 {@link CachedBodyRequestWrapper}）。 */
    public static String cachedBody(HttpServletRequest request) {
        if (request instanceof CachedBodyRequestWrapper wrapper) {
            return wrapper.bodyText();
        }
        return "";
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!IdempotencyKeys.appliesTo(properties, request.getMethod(), request.getRequestURI())) {
            chain.doFilter(request, response);
            return;
        }
        HttpServletRequest wrappedRequest = new CachedBodyRequestWrapper(request);
        ContentCachingResponseWrapper wrappedResponse = new ContentCachingResponseWrapper(response);
        try {
            chain.doFilter(wrappedRequest, wrappedResponse);
        } finally {
            try {
                settle(wrappedRequest, wrappedResponse);
            } catch (RuntimeException e) {
                log.warn("幂等键收尾失败（不影响本次响应）", e);
            } finally {
                // 必须把缓存的响应写回给客户端，否则客户端拿到空响应。
                wrappedResponse.copyBodyToResponse();
            }
        }
    }

    /** 收尾：成功固化回放体，业务失败或异常释放占位。 */
    private void settle(HttpServletRequest request, ContentCachingResponseWrapper response) {
        Object idAttr = request.getAttribute(IdempotencyInterceptor.ATTR_ID);
        if (!(idAttr instanceof Long id)) {
            return;
        }
        Object tenantAttr = request.getAttribute(IdempotencyInterceptor.ATTR_TENANT);
        long tenantId = tenantAttr instanceof Long t ? t : 0L;
        int status = response.getStatus();
        byte[] bytes = response.getContentAsByteArray();
        String body = new String(bytes, StandardCharsets.UTF_8);
        if (status < 200 || status >= 300 || !succeeded(body)) {
            idempotencyService.release(id, tenantId);
            return;
        }
        if (bytes.length > properties.getMaxBodyBytes()) {
            log.warn("幂等响应体 {} 字节超过上限 {}，只存 truncated 标记", bytes.length,
                    properties.getMaxBodyBytes());
            idempotencyService.complete(id, tenantId, status, null, true);
            return;
        }
        idempotencyService.complete(id, tenantId, status, body, false);
    }

    /** 响应体是 {@code code=0} 的统一响应才算成功；解析不了的一律视为不成功（释放占位）。 */
    private boolean succeeded(String body) {
        if (body == null || body.isEmpty()) {
            return false;
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            JsonNode code = node.get("code");
            return code != null && code.isNumber() && code.asInt() == 0;
        } catch (IOException e) {
            return false;
        }
    }
}
