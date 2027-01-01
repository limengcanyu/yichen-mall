package com.yichen.mall.framework.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 幂等拦截器（M90）：四种分流对应的 HTTP 表现，以及「无头放行 / 旁路降级」两条安全路径。
 */
class IdempotencyInterceptorTest {

    private static final String KEY = "7d3f9a2c-4b1e-4f6a-9c2d-1a2b3c4d5e6f";

    private IdempotencyService service;

    private IdempotencyInterceptor interceptor;

    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        service = mock(IdempotencyService.class);
        interceptor = new IdempotencyInterceptor(new IdempotencyProperties(), service, new ObjectMapper());
        response = new MockHttpServletResponse();
    }

    private MockHttpServletRequest post(String uri, String key) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        if (key != null) {
            request.addHeader(IdempotencyInterceptor.HEADER_KEY, key);
        }
        return request;
    }

    @Test
    void passesThroughWhenHeaderAbsent() throws IOException {
        assertTrue(interceptor.preHandle(post("/api/orders", null), response, new Object()));
        verify(service, never()).tryAcquire(any());
    }

    @Test
    void passesThroughWhenPathNotWhitelisted() throws IOException {
        assertTrue(interceptor.preHandle(post("/api/orders/12/cancel", KEY), response, new Object()));
        verify(service, never()).tryAcquire(any());
    }

    @Test
    void rejectsIllegalHeaderWith400() throws IOException {
        assertFalse(interceptor.preHandle(post("/api/orders", "short"), response, new Object()));
        assertEquals(400, response.getStatus());
        assertTrue(response.getContentAsString().contains("Idempotency-Key"));
        verify(service, never()).tryAcquire(any());
    }

    @Test
    void proceedsAndExposesRecordIdWhenAcquired() throws IOException {
        when(service.tryAcquire(any())).thenReturn(IdempotencyAcquire.acquired(42L, 3L));
        MockHttpServletRequest request = post("/api/orders", KEY);

        assertTrue(interceptor.preHandle(request, response, new Object()));
        assertEquals(42L, request.getAttribute(IdempotencyInterceptor.ATTR_ID));
        assertEquals(3L, request.getAttribute(IdempotencyInterceptor.ATTR_TENANT));
        assertEquals(200, response.getStatus());
    }

    @Test
    void replaysOriginalBodyAndMarksHeader() throws IOException {
        when(service.tryAcquire(any()))
                .thenReturn(IdempotencyAcquire.replay(0L, 200, "{\"code\":0,\"data\":{\"id\":11}}", false));

        assertFalse(interceptor.preHandle(post("/api/orders", KEY), response, new Object()));
        assertEquals(200, response.getStatus());
        assertEquals("true", response.getHeader(IdempotencyInterceptor.HEADER_REPLAYED));
        assertEquals("{\"code\":0,\"data\":{\"id\":11}}", response.getContentAsString());
    }

    @Test
    void replaysTruncatedMarkerWhenResponseWasTooLarge() throws IOException {
        when(service.tryAcquire(any())).thenReturn(IdempotencyAcquire.replay(0L, 200, null, true));

        assertFalse(interceptor.preHandle(post("/api/orders", KEY), response, new Object()));
        assertEquals("true", response.getHeader(IdempotencyInterceptor.HEADER_TRUNCATED));
        assertTrue(response.getContentAsString().contains("未缓存"));
    }

    @Test
    void rejects409WhenSameKeyInFlight() throws IOException {
        when(service.tryAcquire(any())).thenReturn(IdempotencyAcquire.inFlight());

        assertFalse(interceptor.preHandle(post("/api/orders", KEY), response, new Object()));
        assertEquals(409, response.getStatus());
        assertEquals("true", response.getHeader(IdempotencyInterceptor.HEADER_IN_FLIGHT));
        assertTrue(response.getContentAsString().contains("\"code\":409"));
        assertTrue(response.getContentAsString().contains("正在处理中"));
    }

    @Test
    void rejects409WhenKeyReusedWithDifferentBody() throws IOException {
        when(service.tryAcquire(any())).thenReturn(IdempotencyAcquire.keyReused());

        assertFalse(interceptor.preHandle(post("/api/orders", KEY), response, new Object()));
        assertEquals(409, response.getStatus());
        assertTrue(response.getContentAsString().contains("不同的请求"));
        assertNull(response.getHeader(IdempotencyInterceptor.HEADER_IN_FLIGHT));
    }

    @Test
    void failsOpenWhenServiceBlowsUp() throws IOException {
        when(service.tryAcquire(any())).thenThrow(new IllegalStateException("db down"));

        MockHttpServletRequest request = post("/api/orders", KEY);
        assertTrue(interceptor.preHandle(request, response, new Object()), "幂等表故障不能拖垮交易");
        assertNull(request.getAttribute(IdempotencyInterceptor.ATTR_ID));
    }
}
