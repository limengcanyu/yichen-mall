package com.yichen.mall.dashboard.service;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 看板统计区间（M41 抽出复用）：区间左闭右开 {@code [start, end)}，天数只认 1/7/30（由调用方归一）。
 *
 * <p>单店看板与跨店看板必须用同一套日期算术，否则两处数字会对不上，所以日期推算只有这一份实现。
 */
record DashboardRange(int days, LocalDate today, LocalDate startDate, LocalDateTime start,
                      LocalDateTime end) {

    /** 以今天为终点向前取 {@code days} 个自然日。 */
    static DashboardRange of(int days) {
        LocalDate today = LocalDate.now();
        LocalDate startDate = today.minusDays(days - 1L);
        return new DashboardRange(days, today, startDate, startDate.atStartOfDay(),
                today.plusDays(1).atStartOfDay());
    }

    /** 上一个等长区间的起点（环比用）。 */
    LocalDateTime prevStart() {
        return start.minusDays(days);
    }

    /** 上一个等长区间的终点（= 本期起点）。 */
    LocalDateTime prevEnd() {
        return start;
    }
}
