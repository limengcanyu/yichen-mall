package com.yichen.mall.framework.job.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.job.JobCodes;
import com.yichen.mall.framework.job.JobDefinition;
import com.yichen.mall.framework.job.JobResult;
import com.yichen.mall.framework.job.JobRunner;
import com.yichen.mall.framework.job.JobScope;
import com.yichen.mall.framework.job.dto.JobRunViews;
import com.yichen.mall.framework.job.entity.JobRun;
import com.yichen.mall.framework.job.entity.JobState;
import com.yichen.mall.framework.job.mapper.JobRunMapper;
import com.yichen.mall.framework.job.mapper.JobStateMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 任务台账查询与手动执行（M88）。
 *
 * <p>三条口径：
 * <ol>
 *   <li>{@code cards} 固定按 {@link JobCodes#ALL} 的顺序、固定四条——**没跑过的任务也要给一张空卡**，
 *       否则页面「任务少了一张」会被误读成任务被删了；</li>
 *   <li>{@code stats} 来自流水表，只含「手动 / 失败 / 有影响」的记录，**不是执行次数**；
 *       成功率只看 {@code totalRuns / failedRuns}（含空跑成功）；</li>
 *   <li>{@code days} 只认 1 / 7 / 30，其它值回落 7 且不报错（沿用看板区间口径）。</li>
 * </ol>
 */
@Component
public class JobRunService {

    /** 导出上限：超过就报错让用户缩小范围，不静默截断。 */
    public static final int MAX_EXPORT_ROWS = 20000;

    private static final int DEFAULT_DAYS = 7;
    private static final List<Integer> DAY_OPTIONS = List.of(1, 7, 30);
    private static final String BOM = "\uFEFF";

    private final JobStateMapper stateMapper;
    private final JobRunMapper runMapper;
    private final JobRunner jobRunner;
    private final List<JobDefinition> jobs;

    public JobRunService(JobStateMapper stateMapper, JobRunMapper runMapper,
                         JobRunner jobRunner, List<JobDefinition> jobs) {
        this.stateMapper = stateMapper;
        this.runMapper = runMapper;
        this.jobRunner = jobRunner;
        this.jobs = jobs;
    }

    /** 每个任务一张卡（{@link JobCodes#ALL}，现五个）+ 近 N 天流水统计。 */
    public JobRunViews.SummaryView summary(int days) {
        int span = daysOf(days);
        Map<String, JobState> states = new LinkedHashMap<>();
        for (JobState state : stateMapper.selectList(new LambdaQueryWrapper<>())) {
            states.put(state.getTaskCode(), state);
        }
        List<JobRunViews.CardView> cards = new ArrayList<>(JobCodes.ALL.size());
        for (JobDefinition job : orderedJobs()) {
            cards.add(cardOf(job, states.get(job.code())));
        }
        JobRunMapper.StatsRow stats = runMapper.statsSince(LocalDateTime.now().minusDays(span));
        return new JobRunViews.SummaryView(cards,
                new JobRunViews.StatsView(span, nz(stats == null ? null : stats.runs()),
                        nz(stats == null ? null : stats.failures()),
                        nz(stats == null ? null : stats.affected())),
                LocalDateTime.now());
    }

    /** 流水分页。 */
    public PageResult<JobRunViews.RunView> page(JobRunViews.Query query) {
        JobRunViews.Query q = normalize(query);
        long pageNo = PageQuery.pageNo(q.pageNo());
        long pageSize = PageQuery.pageSize(q.pageSize(), 20);
        Page<JobRun> page = runMapper.selectPage(new Page<>(pageNo, pageSize), orderedWrapperOf(q));
        List<JobRunViews.RunView> records = page.getRecords().stream().map(this::viewOf).toList();
        return PageResult.of(page.getTotal(), records);
    }

    /**
     * 手动执行一次。
     *
     * @throws BizException 未知编码（1000）、任务正在执行中（1000）、全局任务非平台超管（403）
     */
    public JobResult run(String taskCode) {
        JobDefinition job = jobs.stream()
                .filter(item -> item.code().equals(taskCode))
                .findFirst()
                .orElseThrow(() -> new BizException(ResultCode.BIZ_ERROR.getCode(), "未知的任务编码"));
        return jobRunner.runManual(job);
    }

    /** 导出当前筛选下的流水（10 列 CSV，带 BOM）。 */
    public byte[] export(JobRunViews.Query query) {
        JobRunViews.Query q = normalize(query);
        long total = runMapper.selectCount(wrapperOf(q));
        if (total > MAX_EXPORT_ROWS) {
            throw new BizException(ResultCode.BIZ_ERROR.getCode(),
                    "导出行数超过 " + MAX_EXPORT_ROWS + " 行，请缩小时间范围后再导出");
        }
        List<JobRun> rows = runMapper.selectList(orderedWrapperOf(q));
        StringBuilder sb = new StringBuilder(BOM);
        sb.append("startedAt,taskCode,taskName,triggerType,status,durationMs,tenantCount,"
                + "affectedCount,operator,message\n");
        for (JobRun row : rows) {
            sb.append(cell(text(row.getStartedAt()))).append(',')
                    .append(cell(row.getTaskCode())).append(',')
                    .append(cell(row.getTaskName())).append(',')
                    .append(cell(triggerText(row.getTriggerType()))).append(',')
                    .append(cell(statusText(row.getStatus()))).append(',')
                    .append(cell(text(row.getDurationMs()))).append(',')
                    .append(cell(text(row.getTenantCount()))).append(',')
                    .append(cell(text(row.getAffectedCount()))).append(',')
                    .append(cell(row.getOperator())).append(',')
                    .append(cell(messageOf(row)))
                    .append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** 按 {@link JobCodes#ALL} 排序且固定四条：缺哪个任务就补一张空卡。 */
    private List<JobDefinition> orderedJobs() {
        List<JobDefinition> ordered = new ArrayList<>(JobCodes.ALL.size());
        for (String code : JobCodes.ALL) {
            JobDefinition found = jobs.stream()
                    .filter(item -> item.code().equals(code))
                    .findFirst()
                    .orElse(null);
            ordered.add(found == null ? new MissingJob(code, scopeOf(code)) : found);
        }
        return ordered;
    }

    private JobRunViews.CardView cardOf(JobDefinition job, JobState state) {
        BigDecimal rate = null;
        long totalRuns = 0L;
        long failedRuns = 0L;
        if (state != null && state.getTotalRuns() != null && state.getTotalRuns() > 0) {
            totalRuns = state.getTotalRuns();
            failedRuns = nz(state.getFailedRuns());
            rate = BigDecimal.valueOf((totalRuns - failedRuns) * 100.0 / totalRuns)
                    .setScale(1, RoundingMode.HALF_UP);
        }
        return new JobRunViews.CardView(job.code(), JobCodes.nameOf(job.code()), job.scope().getCode(),
                state != null,
                state == null ? null : state.getLastTriggerType(),
                state == null ? null : state.getLastStatus(),
                state == null ? null : state.getLastStartedAt(),
                state == null ? null : state.getLastFinishedAt(),
                state == null ? null : state.getLastDurationMs(),
                state == null ? null : state.getLastTenantCount(),
                state == null ? null : state.getLastAffectedCount(),
                state == null ? null : state.getLastDetail(),
                state == null ? null : state.getLastError(),
                totalRuns, failedRuns,
                state == null ? 0 : (int) nz(state.getConsecutiveFailures()),
                rate);
    }

    private JobRunViews.RunView viewOf(JobRun row) {
        return new JobRunViews.RunView(row.getId(), row.getTaskCode(), row.getTaskName(),
                nz(row.getTriggerType()), nz(row.getStatus()), row.getStartedAt(), row.getFinishedAt(),
                nz(row.getDurationMs()), nz(row.getTenantCount()), nz(row.getAffectedCount()),
                row.getDetail(), row.getError(), row.getOperator());
    }

    private LambdaQueryWrapper<JobRun> wrapperOf(JobRunViews.Query q) {
        LambdaQueryWrapper<JobRun> wrapper = new LambdaQueryWrapper<JobRun>()
                .ge(JobRun::getStartedAt, LocalDateTime.now().minusDays(daysOf(q.days())));
        if (q.taskCode() != null && !q.taskCode().isBlank()) {
            wrapper.eq(JobRun::getTaskCode, q.taskCode().trim());
        }
        if (q.status() != null && (q.status() == JobResult.STATUS_SUCCESS || q.status() == JobResult.STATUS_FAILED)) {
            wrapper.eq(JobRun::getStatus, q.status());
        }
        if (q.triggerType() != null && (q.triggerType() == JobResult.TRIGGER_SCHEDULED
                || q.triggerType() == JobResult.TRIGGER_MANUAL)) {
            wrapper.eq(JobRun::getTriggerType, q.triggerType());
        }
        return wrapper;
    }

    /**
     * 列表与导出共用「按开始时间倒序、同刻按 id 倒序」的排序。
     *
     * <p>排序必须写在 wrapper 里：{@code selectPage} 不会自带 order by，漏写会退化成主键序
     * （M88 第 62 套 e2e 曾因此红过——页面看着是「有事流水」，顺序却是插入序）。
     */
    private LambdaQueryWrapper<JobRun> orderedWrapperOf(JobRunViews.Query q) {
        return wrapperOf(q).orderByDesc(JobRun::getStartedAt).orderByDesc(JobRun::getId);
    }

    /** 校验并归一：未知编码报错，其余非法值静默回落（不打断查询）。 */
    private JobRunViews.Query normalize(JobRunViews.Query query) {
        String code = query.taskCode();
        if (code != null && !code.isBlank() && !JobCodes.known(code.trim())) {
            throw new BizException(ResultCode.BIZ_ERROR.getCode(), "未知的任务编码");
        }
        return new JobRunViews.Query(code == null || code.isBlank() ? null : code.trim(),
                query.status(), query.triggerType(), daysOf(query.days()),
                query.pageNo(), query.pageSize());
    }

    /** 编码 → 执行范围：空卡也要显示正确的范围（全局任务不按店铺算）。 */
    private static JobScope scopeOf(String code) {
        return JobCodes.TENANT_EXPIRE.equals(code) ? JobScope.GLOBAL : JobScope.TENANT;
    }

    private static int daysOf(int days) {
        return DAY_OPTIONS.contains(days) ? days : DEFAULT_DAYS;
    }

    private static String triggerText(Integer triggerType) {
        return nz(triggerType) == JobResult.TRIGGER_MANUAL ? "手动" : "定时";
    }

    private static String statusText(Integer status) {
        return nz(status) == JobResult.STATUS_FAILED ? "失败" : "成功";
    }

    private static String messageOf(JobRun row) {
        if (row.getError() != null && !row.getError().isBlank()) {
            return "失败: " + row.getError();
        }
        return row.getDetail() == null ? "" : row.getDetail();
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /** CSV 单元格：含逗号/引号/换行时加引号并双写引号（Excel 与自家解析器同口径）。 */
    private static String cell(String value) {
        if (value == null) {
            return "";
        }
        if (value.indexOf(',') < 0 && value.indexOf('"') < 0
                && value.indexOf('\n') < 0 && value.indexOf('\r') < 0) {
            return value;
        }
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    private static long nz(Long value) {
        return value == null ? 0L : value;
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    /** 代码里缺了这个任务时的占位（只出现在卡上，不能手动执行）。 */
    private record MissingJob(String code, JobScope scope) implements JobDefinition {

        @Override
        public JobScope scope() {
            return scope;
        }

        @Override
        public int runOnce() {
            return 0;
        }
    }
}
