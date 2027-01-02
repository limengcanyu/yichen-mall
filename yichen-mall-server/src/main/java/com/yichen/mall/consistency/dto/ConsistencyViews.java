package com.yichen.mall.consistency.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 一致性巡检的接口视图（M92）。
 *
 * <p>三个必须在字段里交代清楚的事实：级别（高/中/低）、口径（description）、出问题去哪修（hint）——
 * 页面不自己拼文案，避免「后端改了口径、页面还写着旧的」。
 */
public final class ConsistencyViews {

    private ConsistencyViews() {
    }

    /** 清单项（不含结果）。 */
    public record ItemView(String code, String title, String domain, String domainLabel,
                           int severity, String severityLabel, String description, String hint) {
    }

    /**
     * 单项检查结果。
     *
     * @param count    违规条数；{@code null} 表示这一项执行失败（看 {@code error}）
     * @param samples  前 5 条样本（列名即页面表头），通过时不返回样本
     * @param error    执行失败原因（成功为 {@code null}）
     */
    public record CheckView(String code, String title, String domain, String domainLabel,
                           int severity, String severityLabel, String description, String hint,
                           Long count, List<Map<String, Object>> samples, String error) {

        /** 是否发现违规。 */
        public boolean violated() {
            return count != null && count > 0;
        }

        /** 是否执行失败（SQL 抛错）。 */
        public boolean failed() {
            return error != null;
        }
    }

    /**
     * 一次巡检报告。
     *
     * @param total    执行的检查项数
     * @param passed   通过项数
     * @param violated 发现违规的项数
     * @param failed   执行失败的项数（SQL 异常，不等于违规）
     */
    public record Report(LocalDateTime ranAt, long elapsedMs, int total, int passed, int violated, int failed,
                         List<CheckView> items) {
    }

    /** 巡检请求：{@code codes} 省略即全跑。 */
    public record RunRequest(List<String> codes) {
    }
}
