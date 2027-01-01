package com.yichen.mall.framework.job.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 任务台账的返回结构（M88）。
 *
 * <p>全部用 record + 包装类型：只读视图不做 DTO 校验，空值语义由页面决定
 * （如 {@code hasRun = false} 的卡、{@code successRate = null} 的零次运行）。
 */
public final class JobRunViews {

    private JobRunViews() {
    }

    /**
     * 一张任务卡：最近一次执行快照 + 累计计数。
     *
     * @param hasRun        是否至少跑过一次（false 时其余字段全为 null / 0）
     * @param successRate   成功率（百分比，{@code totalRuns = 0} 时为 null，不除零）
     */
    public record CardView(String taskCode, String taskName, int scope, boolean hasRun,
                           Integer lastTriggerType, Integer lastStatus,
                           LocalDateTime lastStartedAt, LocalDateTime lastFinishedAt,
                           Integer lastDurationMs, Integer lastTenantCount, Integer lastAffectedCount,
                           String lastDetail, String lastError,
                           long totalRuns, long failedRuns, int consecutiveFailures,
                           BigDecimal successRate) {
    }

    /** 近 N 天的流水统计（只含有事记录，不是全量执行次数）。 */
    public record StatsView(int days, long runs, long failures, long affected) {
    }

    /** 概览：四张卡（固定顺序，未跑过也给空卡）+ 流水统计。 */
    public record SummaryView(List<CardView> cards, StatsView stats, LocalDateTime generatedAt) {
    }

    /** 一行流水。 */
    public record RunView(Long id, String taskCode, String taskName, int triggerType, int status,
                          LocalDateTime startedAt, LocalDateTime finishedAt, long durationMs,
                          int tenantCount, int affectedCount, String detail, String error, String operator) {
    }

    /**
     * 查询条件。
     *
     * @param taskCode    任务编码，null 表示全部；未知编码由服务层报错
     * @param status      2 成功 / 3 失败，其它值视为不筛选
     * @param triggerType 1 定时 / 2 手动，其它值视为不筛选
     * @param days        统计区间，只认 1 / 7 / 30，非法回落 7
     */
    public record Query(String taskCode, Integer status, Integer triggerType, int days,
                        long pageNo, long pageSize) {
    }
}
