package com.yichen.mall.framework.job;

import com.yichen.mall.framework.job.entity.JobRun;
import com.yichen.mall.framework.job.mapper.JobRunMapper;
import com.yichen.mall.framework.job.mapper.JobStateMapper;
import com.yichen.mall.framework.tenant.TenantContext;
import org.springframework.stereotype.Component;

/**
 * 台账落库（M88）：把一次 {@link JobResult} 写进「最近一次状态」与「有事流水」。
 *
 * <p>从 {@link JobRunner} 里单独抽出，是为了让单测能只验记录语义（何时写 state、何时写流水），
 * 不必构造租户遍历。
 *
 * <p>三条写入口径：
 * <ol>
 *   <li>state 永远写（含空跑成功），先 {@code INSERT IGNORE} 占位再一条 UPDATE 原子自增；</li>
 *   <li>流水只在「手动触发 / 失败 / 影响数 &gt; 0」时写——空跑不写，避免每分钟四行噪音；</li>
 *   <li>租户归属取写入时刻的 {@link TenantContext}（定时任务在主线程写，通常是 0 号店；
 *       手动触发写当前店铺，子店的运维记录不会串到平台）。</li>
 * </ol>
 */
@Component
public class JobRunRecorder {

    /** 失败原因的落库上限（与 DDL 的 VARCHAR(500) 对齐）。 */
    public static final int ERROR_MAX = 500;
    /** 一行摘要的落库上限（与 DDL 的 VARCHAR(200) 对齐）。 */
    public static final int DETAIL_MAX = 200;

    private final JobStateMapper stateMapper;
    private final JobRunMapper runMapper;

    public JobRunRecorder(JobStateMapper stateMapper, JobRunMapper runMapper) {
        this.stateMapper = stateMapper;
        this.runMapper = runMapper;
    }

    /**
     * 写一次执行记录。
     *
     * @param result   执行结果
     * @param operator 触发人（定时为 {@code system}）
     */
    public void record(JobResult result, String operator) {
        writeState(result);
        if (result.triggerType() == JobResult.TRIGGER_MANUAL || result.failed() || result.affectedCount() > 0) {
            writeRun(result, operator);
        }
    }

    private void writeState(JobResult result) {
        String detail = truncate(result.detail(), DETAIL_MAX);
        String error = truncate(result.error(), ERROR_MAX);
        int failedInc = result.failed() ? 1 : 0;
        int rows = updateState(result, detail, error, failedInc);
        if (rows > 0) {
            return;
        }
        // 占位行不存在（首次执行）：补插一次再更新
        stateMapper.insertIgnore(TenantContext.getTenantId(), result.taskCode(), result.taskName(),
                result.startedAt());
        updateState(result, detail, error, failedInc);
    }

    private int updateState(JobResult result, String detail, String error, int failedInc) {
        return stateMapper.updateRun(result.taskCode(), result.taskName(), result.triggerType(),
                result.status(), result.startedAt(), result.finishedAt(), result.durationMs(),
                result.tenantCount(), result.affectedCount(), detail, error, failedInc);
    }

    private void writeRun(JobResult result, String operator) {
        JobRun run = new JobRun();
        run.setTaskCode(result.taskCode());
        run.setTaskName(result.taskName());
        run.setTriggerType(result.triggerType());
        run.setStatus(result.status());
        run.setStartedAt(result.startedAt());
        run.setFinishedAt(result.finishedAt());
        run.setDurationMs((int) Math.min(result.durationMs(), Integer.MAX_VALUE));
        run.setTenantCount(result.tenantCount());
        run.setAffectedCount(result.affectedCount());
        run.setDetail(truncate(result.detail(), DETAIL_MAX));
        run.setError(truncate(result.error(), ERROR_MAX));
        run.setOperator(operator == null || operator.isBlank() ? "system" : operator);
        run.setTenantId(TenantContext.getTenantId());
        runMapper.insert(run);
    }

    /** 按字符截断（不按字节，避免把中文截成半个）。 */
    static String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max);
    }
}
