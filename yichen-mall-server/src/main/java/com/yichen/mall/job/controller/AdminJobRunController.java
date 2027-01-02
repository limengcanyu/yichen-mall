package com.yichen.mall.job.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.job.JobResult;
import com.yichen.mall.framework.job.dto.JobRunViews;
import com.yichen.mall.framework.job.service.JobRunService;
import com.yichen.mall.framework.web.CsvDownload;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端定时任务台账（M88）：看「跑没跑」，查「有事的那几次」，手动跑一次。
 *
 * <p>四个任务本体分别在 trade（关单 / 确认收货 / 关售后）与 server（店铺到期），
 * 台账把它们统一成 {@code JobCodes} 里的四个编码，页面与接口都按编码寻址。
 */
@RestController
@RequestMapping("/api/admin/job-runs")
@Tag(name = "管理端-定时任务", description = "四个定时任务的最近一次执行状态、有事流水、手动执行一次与 CSV 导出（仅 ADMIN）")
public class AdminJobRunController {

    private final JobRunService jobRunService;

    public AdminJobRunController(JobRunService jobRunService) {
        this.jobRunService = jobRunService;
    }

    @GetMapping("/summary")
    @Operation(summary = "任务概览",
            description = "返回四张任务卡（固定顺序，未跑过的任务给空卡 hasRun=false）与近 N 天流水统计。"
                    + "成功率来自累计计数（含空跑成功），不是流水行数。days 只认 1/7/30，其它值按 7。")
    public R<JobRunViews.SummaryView> summary(
            @Parameter(description = "统计区间（天），只认 1 / 7 / 30，非法回落 7", example = "7")
            @RequestParam(defaultValue = "7") int days) {
        return R.ok(jobRunService.summary(days));
    }

    @GetMapping
    @Operation(summary = "任务流水列表",
            description = "按开始时间倒序分页，只含「手动触发 / 执行失败 / 影响数 > 0」的记录。"
                    + "taskCode 未知报「未知的任务编码」；status 只认 2 成功 / 3 失败，"
                    + "triggerType 只认 1 定时 / 2 手动，其它值视为不筛选。")
    public R<PageResult<JobRunViews.RunView>> page(
            @Parameter(description = "任务编码：ORDER_TIMEOUT / AUTO_CONFIRM / REFUND_TIMEOUT / TENANT_EXPIRE / CONSISTENCY_CHECK",
                    example = "ORDER_TIMEOUT")
            @RequestParam(required = false) String taskCode,
            @Parameter(description = "结果：2 成功 / 3 失败", example = "3")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "触发方式：1 定时 / 2 手动", example = "2")
            @RequestParam(required = false) Integer triggerType,
            @Parameter(description = "统计区间（天），只认 1 / 7 / 30，非法回落 7", example = "7")
            @RequestParam(defaultValue = "7") int days,
            @Parameter(description = "页码，从 1 开始", example = "1")
            @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "页大小，最大 100", example = "20")
            @RequestParam(defaultValue = "20") long pageSize) {
        return R.ok(jobRunService.page(new JobRunViews.Query(taskCode, status, triggerType, days,
                pageNo, pageSize)));
    }

    @PostMapping("/{taskCode}/run")
    @Operation(summary = "手动执行一次",
            description = "逐店铺任务只跑当前店铺（不碰别的店铺）；店铺到期停用是全局任务，"
                    + "仅平台超管可触发，子店返回 403。任务正在执行中返回「任务正在执行中，请稍后重试」。"
                    + "执行失败也按 HTTP 200 返回，结果里 status=3 并带 error，由页面展示失败原因。")
    public R<JobResult> run(
            @Parameter(description = "任务编码：ORDER_TIMEOUT / AUTO_CONFIRM / REFUND_TIMEOUT / TENANT_EXPIRE / CONSISTENCY_CHECK",
                    required = true, example = "REFUND_TIMEOUT")
            @PathVariable String taskCode) {
        return R.ok(jobRunService.run(taskCode));
    }

    @GetMapping("/export")
    @Operation(summary = "导出任务流水 CSV",
            description = "与列表同一套筛选；10 列（startedAt / taskCode / taskName / triggerType / status / "
                    + "durationMs / tenantCount / affectedCount / operator / message），UTF-8 + BOM。"
                    + "超过 20000 行直接拒绝，请缩小时间范围。")
    public ResponseEntity<byte[]> export(
            @Parameter(description = "任务编码", example = "ORDER_TIMEOUT")
            @RequestParam(required = false) String taskCode,
            @Parameter(description = "结果：2 成功 / 3 失败", example = "3")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "触发方式：1 定时 / 2 手动", example = "2")
            @RequestParam(required = false) Integer triggerType,
            @Parameter(description = "统计区间（天），只认 1 / 7 / 30，非法回落 7", example = "7")
            @RequestParam(defaultValue = "7") int days) {
        byte[] body = jobRunService.export(new JobRunViews.Query(taskCode, status, triggerType, days, 1, 20));
        return CsvDownload.of(body, CsvDownload.stamped("job-runs"));
    }
}
