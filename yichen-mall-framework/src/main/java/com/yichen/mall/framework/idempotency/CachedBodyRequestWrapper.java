package com.yichen.mall.framework.idempotency;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * 可重复读的请求包装（M90）：把请求体一次性读进内存，任何一方（幂等哈希 / Spring 参数绑定）都能再读。
 *
 * <p>为什么不用 Spring 的 {@code ContentCachingRequestWrapper}：它只记录「被谁读过」的内容，**不重放**，
 * 提前在拦截器里读一次就会让下游 {@code @RequestBody} 拿到空 body（本期首跑就踩到 500
 * 「Required request body is missing」）。所以这里自带一份 {@code byte[]} 并在 {@code getInputStream} /
 * {@code getReader} 里重新供给。
 */
final class CachedBodyRequestWrapper extends HttpServletRequestWrapper {

    private final byte[] body;

    CachedBodyRequestWrapper(HttpServletRequest request) throws IOException {
        super(request);
        this.body = request.getInputStream().readAllBytes();
    }

    byte[] body() {
        return body;
    }

    String bodyText() {
        return new String(body, StandardCharsets.UTF_8);
    }

    @Override
    public ServletInputStream getInputStream() {
        ByteArrayInputStream source = new ByteArrayInputStream(body);
        return new ServletInputStream() {
            @Override
            public boolean isFinished() {
                return source.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener listener) {
                throw new UnsupportedOperationException("幂等请求包装不支持异步读取");
            }

            @Override
            public int read() {
                return source.read();
            }

            @Override
            public int read(byte[] buf, int offset, int length) {
                return source.read(buf, offset, length);
            }
        };
    }

    @Override
    public BufferedReader getReader() {
        return new BufferedReader(new InputStreamReader(new ByteArrayInputStream(body), StandardCharsets.UTF_8));
    }

    @Override
    public int getContentLength() {
        return body.length;
    }

    @Override
    public long getContentLengthLong() {
        return body.length;
    }
}
