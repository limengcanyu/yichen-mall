package com.yichen.mall.framework.web;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 解析客户端真实 IP：优先反向代理头，其次直连地址。
 *
 * <p>nginx 默认只带 X-Real-IP，若配置了多级代理可按 X-Forwarded-For 取第一跳。
 */
public final class ClientIp {

    private static final String UNKNOWN = "unknown";

    private ClientIp() {
    }

    public static String resolve(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (isPresent(forwarded)) {
            int comma = forwarded.indexOf(',');
            return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (isPresent(realIp)) {
            return realIp.trim();
        }
        return request.getRemoteAddr();
    }

    private static boolean isPresent(String value) {
        return value != null && !value.isBlank() && !UNKNOWN.equalsIgnoreCase(value.trim());
    }
}
