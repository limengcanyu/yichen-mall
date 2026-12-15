package com.yichen.mall.framework.web;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 客户端 IP 解析单测：代理头优先，缺失时回落到直连地址。
 */
class ClientIpTest {

    @Test
    void prefersFirstHopOfForwardedFor() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.9");
        request.addHeader("X-Forwarded-For", "203.0.113.7, 10.0.0.2");

        assertEquals("203.0.113.7", ClientIp.resolve(request));
    }

    @Test
    void fallsBackToRealIpHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.9");
        request.addHeader("X-Real-IP", "198.51.100.8");

        assertEquals("198.51.100.8", ClientIp.resolve(request));
    }

    @Test
    void ignoresUnknownHeaderValues() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.9");
        request.addHeader("X-Forwarded-For", "unknown");
        request.addHeader("X-Real-IP", " ");

        assertEquals("10.0.0.9", ClientIp.resolve(request));
    }

    @Test
    void fallsBackToRemoteAddrWithoutHeaders() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");

        assertEquals("127.0.0.1", ClientIp.resolve(request));
    }
}
