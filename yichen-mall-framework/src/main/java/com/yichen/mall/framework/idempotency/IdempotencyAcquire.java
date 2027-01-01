package com.yichen.mall.framework.idempotency;

/**
 * 一次幂等尝试的结果（M90）。
 *
 * <p>四种形态对应设计文档 §4.2：占位成功放行、原样回放、处理中 409、键复用 409。
 */
public final class IdempotencyAcquire {

    /** 占位成功：本次是第一个持有者，请求继续往下走。 */
    public enum Result {
        ACQUIRED,
        REPLAY,
        IN_FLIGHT,
        KEY_REUSED
    }

    private final Result result;

    private final Long id;

    private final long tenantId;

    private final Integer httpStatus;

    private final String body;

    private final boolean truncated;

    private IdempotencyAcquire(Result result, Long id, long tenantId, Integer httpStatus, String body,
            boolean truncated) {
        this.result = result;
        this.id = id;
        this.tenantId = tenantId;
        this.httpStatus = httpStatus;
        this.body = body;
        this.truncated = truncated;
    }

    public static IdempotencyAcquire acquired(long id, long tenantId) {
        return new IdempotencyAcquire(Result.ACQUIRED, id, tenantId, null, null, false);
    }

    public static IdempotencyAcquire replay(long tenantId, Integer httpStatus, String body, boolean truncated) {
        return new IdempotencyAcquire(Result.REPLAY, null, tenantId, httpStatus, body, truncated);
    }

    public static IdempotencyAcquire inFlight() {
        return new IdempotencyAcquire(Result.IN_FLIGHT, null, 0L, null, null, false);
    }

    public static IdempotencyAcquire keyReused() {
        return new IdempotencyAcquire(Result.KEY_REUSED, null, 0L, null, null, false);
    }

    public Result getResult() {
        return result;
    }

    public Long getId() {
        return id;
    }

    public long getTenantId() {
        return tenantId;
    }

    public Integer getHttpStatus() {
        return httpStatus;
    }

    public String getBody() {
        return body;
    }

    public boolean isTruncated() {
        return truncated;
    }
}
