package com.yichen.mall.framework.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 幂等过滤器（M90）：收尾的四种结局（成功固化 / 业务失败释放 / 响应过大 / 未占位跳过），
 * 以及「响应字节必须回写给客户端」这条务实约束。
 */
class IdempotencyFilterTest {

    private IdempotencyService service;

    private IdempotencyProperties properties;

    private IdempotencyFilter filter;

    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        service = mock(IdempotencyService.class);
        properties = new IdempotencyProperties();
        filter = new IdempotencyFilter(properties, service, new ObjectMapper());
        response = new MockHttpServletResponse();
    }

    private static FilterChain chainWriting(int status, String body) {
        return (req, res) -> {
            HttpServletResponse http = (HttpServletResponse) res;
            http.setStatus(status);
            http.setContentType("application/json;charset=UTF-8");
            http.getWriter().write(body);
        };
    }

    private MockHttpServletRequest writtenRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/orders");
        request.setAttribute(IdempotencyInterceptor.ATTR_ID, 42L);
        request.setAttribute(IdempotencyInterceptor.ATTR_TENANT, 5L);
        return request;
    }

    @Test
    void settlesSuccessfulResponseWithBody() throws Exception {
        MockHttpServletRequest request = writtenRequest();

        filter.doFilter(request, response, chainWriting(200, "{\"code\":0,\"data\":{\"id\":11}}"));

        verify(service).complete(42L, 5L, 200, "{\"code\":0,\"data\":{\"id\":11}}", false);
        assertEquals("{\"code\":0,\"data\":{\"id\":11}}", response.getContentAsString(),
                "缓存响应必须回写给客户端，否则客户端拿到空 body");
    }

    @Test
    void releasesPlaceholderOnBusinessFailure() throws Exception {
        filter.doFilter(writtenRequest(), response, chainWriting(200, "{\"code\":1000,\"msg\":\"库存不足\"}"));

        verify(service).release(42L, 5L);
        verify(service, never()).complete(anyLong(), anyLong(), anyInt(), any(), anyBoolean());
        assertTrue(response.getContentAsString().contains("库存不足"));
    }

    @Test
    void releasesPlaceholderOnServerError() throws Exception {
        filter.doFilter(writtenRequest(), response, chainWriting(500, "{\"code\":500,\"msg\":\"系统繁忙\"}"));

        verify(service).release(42L, 5L);
    }

    @Test
    void marksTruncatedWhenBodyExceedsLimit() throws Exception {
        properties.setMaxBodyBytes(8);

        filter.doFilter(writtenRequest(), response, chainWriting(200, "{\"code\":0,\"data\":\"0123456789\"}"));

        verify(service).complete(42L, 5L, 200, null, true);
        assertTrue(response.getContentAsString().contains("0123456789"), "首跑响应仍要原样给客户端");
    }

    @Test
    void skipsWhenPathNotWhitelisted() throws Exception {
        MockHttpServletRequest request = writtenRequest();
        request.setRequestURI("/api/orders/12/cancel");

        filter.doFilter(request, response, chainWriting(200, "{\"code\":0}"));

        verify(service, never()).complete(anyLong(), anyLong(), anyInt(), anyString(), anyBoolean());
        verify(service, never()).release(anyLong(), anyLong());
        assertEquals("{\"code\":0}", response.getContentAsString());
    }

    @Test
    void skipsWhenNoPlaceholderWasTaken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/orders");

        filter.doFilter(request, response, chainWriting(200, "{\"code\":0}"));

        verify(service, never()).complete(anyLong(), anyLong(), anyInt(), any(), anyBoolean());
        verify(service, never()).release(anyLong(), anyLong());
    }

    @Test
    void downstreamStillReadsBodyAfterIdempotencyTookItsHash() throws Exception {
        // 反向证明：拦截器先读走 body 之后，Controller 的 @RequestBody 仍要读得到（否则下单 500）
        MockHttpServletRequest request = writtenRequest();
        request.setContent("{\"skuIds\":[1]}".getBytes(StandardCharsets.UTF_8));
        StringBuilder seen = new StringBuilder();
        FilterChain chain = (req, res) -> {
            HttpServletRequest http = (HttpServletRequest) req;
            seen.append(IdempotencyFilter.cachedBody(http));
            seen.append("|");
            seen.append(new String(http.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
            HttpServletResponse httpRes = (HttpServletResponse) res;
            httpRes.setStatus(200);
            httpRes.getWriter().write("{\"code\":0}");
        };

        filter.doFilter(request, response, chain);

        assertEquals("{\"skuIds\":[1]}|{\"skuIds\":[1]}", seen.toString(), "请求体必须可重复读");
        verify(service).complete(42L, 5L, 200, "{\"code\":0}", false);
    }
}
