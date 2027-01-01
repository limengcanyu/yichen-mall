package com.yichen.mall.audit.controller;

import com.yichen.mall.audit.dto.OperLogViews;
import com.yichen.mall.audit.service.OperLogQueryService;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.web.CsvDownload;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理端操作审计（M89）：查「谁在哪个店改了什么」，看动作分布，导出留档。
 *
 * <p>只本店可见（租户插件自动补 {@code tenant_id} 条件）；平台超管看平台自营的动作，子店看子店的。
 * 不提供跨店视图——那需要跨租户 SQL，违反 R1。
 */
@RestController
@RequestMapping("/api/admin/oper-logs")
@Tag(name = "管理端-操作审计", description = "写操作留痕的查询、概览、动作清单与 CSV 导出（仅 ADMIN，只本店可见）")
public class AdminOperLogController {

    private final OperLogQueryService operLogQueryService;

    public AdminOperLogController(OperLogQueryService operLogQueryService) {
        this.operLogQueryService = operLogQueryService;
    }

    @GetMapping
    @Operation(summary = "审计列表",
            description = "按操作时间倒序分页（同一秒按 id 兜底）。module / action / targetType 精确筛选、"
                    + "targetNo 精确匹配、keyword 同时模糊 summary 与 target_no（≤32 字）、"
                    + "status 只认 1 成功 / 0 失败、days 只认 1/7/30/90 非法回落 7；未知筛选值视为不筛选，不报错。")
    public R<PageResult<OperLogViews.ListView>> page(
            @Parameter(description = "模块码：goods / stock / refund / finance / marketing / shop / job",
                    example = "stock")
            @RequestParam(required = false) String module,
            @Parameter(description = "动作码，例如 sku.cost-price", example = "sku.cost-price")
            @RequestParam(required = false) String action,
            @Parameter(description = "操作人账号（精确匹配）", example = "admin")
            @RequestParam(required = false) String operator,
            @Parameter(description = "对象类型：sku / refund / stocktake / tenant / coupon / account / job",
                    example = "sku")
            @RequestParam(required = false) String targetType,
            @Parameter(description = "单号（精确匹配），例如 SP001-0001", example = "SP001-0001")
            @RequestParam(required = false) String targetNo,
            @Parameter(description = "关键词：同时模糊摘要与单号，最多 32 字", example = "成本价")
            @RequestParam(required = false) String keyword,
            @Parameter(description = "结果：1 成功 / 0 失败", example = "0")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "统计区间（天），只认 1 / 7 / 30 / 90，非法回落 7", example = "7")
            @RequestParam(defaultValue = "7") int days,
            @Parameter(description = "页码，从 1 开始", example = "1")
            @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，默认 20", example = "20")
            @RequestParam(defaultValue = "20") long pageSize) {
        return R.ok(operLogQueryService.page(new OperLogViews.Query(module, action, operator, targetType,
                targetNo, keyword, status, days, pageNo, pageSize)));
    }

    @GetMapping("/summary")
    @Operation(summary = "审计概览",
            description = "近 N 天的总数 / 失败数 / 操作人数 / 今日条数，加上按模块分布（只列有数据的模块，"
                    + "次数降序）与操作人排行（前 5）。days 只认 1/7/30/90，非法回落 7。")
    public R<OperLogViews.SummaryView> summary(
            @Parameter(description = "统计区间（天），只认 1 / 7 / 30 / 90，非法回落 7", example = "7")
            @RequestParam(defaultValue = "7") int days) {
        return R.ok(operLogQueryService.summary(days));
    }

    @GetMapping("/actions")
    @Operation(summary = "动作清单",
            description = "区间内出现过的动作（模块 × 动作码 × 中文名 × 对象类型 × 次数），"
                    + "按模块固定顺序、次数降序、动作码升序。前端筛选下拉与「我们在审哪些动作」都看这里。")
    public R<List<OperLogViews.ActionView>> actions(
            @Parameter(description = "统计区间（天），只认 1 / 7 / 30 / 90，非法回落 7", example = "30")
            @RequestParam(defaultValue = "30") int days) {
        return R.ok(operLogQueryService.actions(days));
    }

    @GetMapping("/export")
    @Operation(summary = "导出审计 CSV",
            description = "按当前筛选导出 12 列（createdAt, moduleName, actionName, operatorName, role, "
                    + "targetType, targetNo, summary, status, errorMsg, requestUri, costMs），UTF-8 带 BOM，"
                    + "超 20000 行拒绝（提示缩小时间范围）。")
    public ResponseEntity<byte[]> export(
            @Parameter(description = "模块码", example = "stock")
            @RequestParam(required = false) String module,
            @Parameter(description = "动作码", example = "stock.adjust")
            @RequestParam(required = false) String action,
            @Parameter(description = "操作人账号", example = "admin")
            @RequestParam(required = false) String operator,
            @Parameter(description = "对象类型", example = "sku")
            @RequestParam(required = false) String targetType,
            @Parameter(description = "单号（精确匹配）", example = "SP001-0001")
            @RequestParam(required = false) String targetNo,
            @Parameter(description = "关键词：同时模糊摘要与单号", example = "成本价")
            @RequestParam(required = false) String keyword,
            @Parameter(description = "结果：1 成功 / 0 失败", example = "1")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "统计区间（天），只认 1 / 7 / 30 / 90，非法回落 7", example = "7")
            @RequestParam(defaultValue = "7") int days) {
        byte[] body = operLogQueryService.export(new OperLogViews.Query(module, action, operator, targetType,
                targetNo, keyword, status, days, 1, 1));
        return CsvDownload.of(body, CsvDownload.stamped("oper-logs"));
    }
}
