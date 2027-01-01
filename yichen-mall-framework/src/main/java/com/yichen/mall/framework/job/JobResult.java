package com.yichen.mall.framework.job;

import java.time.LocalDateTime;

/**
 * 一次任务执行的结果（M88），既是接口返回体也是台账落库的入参。
 *
 * @param taskCode      任务编码
 * @param taskName      任务中文名快照
 * @param triggerType   1 定时 / 2 手动
 * @param status        2 成功 / 3 失败
 * @param startedAt     开始时间（应用时钟）
 * @param finishedAt    结束时间（应用时钟）
 * @param durationMs    耗时（{@code System.nanoTime} 差值，不受时钟回拨影响）
 * @param tenantCount   覆盖店铺数
 * @param affectedCount 影响单数
 * @param detail        一行摘要（失败时为 null）
 * @param error         失败原因（成功时为 null）
 */
public record JobResult(String taskCode, String taskName, int triggerType, int status,
                        LocalDateTime startedAt, LocalDateTime finishedAt, long durationMs,
                        int tenantCount, int affectedCount, String detail, String error) {

    /** 触发类型：定时。 */
    public static final int TRIGGER_SCHEDULED = 1;
    /** 触发类型：手动。 */
    public static final int TRIGGER_MANUAL = 2;
    /** 结果：成功。 */
    public static final int STATUS_SUCCESS = 2;
    /** 结果：失败。 */
    public static final int STATUS_FAILED = 3;

    public boolean failed() {
        return status == STATUS_FAILED;
    }
}
