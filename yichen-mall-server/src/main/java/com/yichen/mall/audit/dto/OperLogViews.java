package com.yichen.mall.audit.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 操作审计的返回结构（M89）。
 *
 * <p>只读视图一律 record + 包装类型：不做 DTO 校验，空值语义交给页面
 * （{@code errorMsg} 为空表示成功；{@code detail} 为空表示这次动作没有明细）。
 */
public final class OperLogViews {

    private OperLogViews() {
    }

    /** 一行审计。{@code moduleName} 由后端 {@code OperModules} 现查，前端不维护第二份映射。 */
    public record ListView(Long id, String module, String moduleName, String action, String actionName,
                           Long operatorId, String operatorName, String role,
                           String targetType, Long targetId, String targetNo,
                           String summary, String detail,
                           String requestUri, String httpMethod,
                           int status, String errorMsg, long costMs, LocalDateTime createdAt) {
    }

    /** 按模块分组的计数（只列有数据的模块）。 */
    public record ModuleStatView(String module, String moduleName, long count, long failed) {
    }

    /** 操作人排行（前 5）。 */
    public record OperatorStatView(String operatorName, long count, long failed) {
    }

    /** 概览：五数 + 模块分布 + 操作人排行。 */
    public record SummaryView(int days, long total, long failed, long operators, long todayTotal,
                              List<ModuleStatView> byModule, List<OperatorStatView> topOperators,
                              LocalDateTime generatedAt) {
    }

    /** 动作清单（「我们到底在审哪些动作」的出口，也是前端筛选下拉的数据源）。 */
    public record ActionView(String module, String moduleName, String action, String actionName,
                             String targetType, long count) {
    }

    /**
     * 查询条件。
     *
     * @param module     模块码，null/未知值视为不筛选
     * @param action     动作码，null 视为不筛选
     * @param operator   操作人账号，null 视为不筛选
     * @param targetType 对象类型，null 视为不筛选
     * @param targetNo   单号精确匹配，null 视为不筛选
     * @param keyword    同时模糊 summary 与 target_no（≤32 字）
     * @param status     1 成功 / 0 失败，其它值视为不筛选
     * @param days       区间，只认 1 / 7 / 30 / 90，非法回落 7
     */
    public record Query(String module, String action, String operator, String targetType,
                        String targetNo, String keyword, Integer status, int days,
                        long pageNo, long pageSize) {
    }
}
