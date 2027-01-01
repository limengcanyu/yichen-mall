package com.yichen.mall.framework.job;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.audit.AuditAction;
import com.yichen.mall.framework.audit.AuditContext;
import com.yichen.mall.framework.audit.OperModules;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.framework.tenant.TenantDirectory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 任务执行编排（M88）：重入保护 → 计时 → 逐租户循环 / 全局一次 → 失败捕获 → 台账落库。
 *
 * <p>任务实现类只保留「当前租户跑一次」的业务逻辑（{@link JobDefinition#runOnce()}），
 * {@code @Scheduled} 方法体退化成一行 {@code runner.runScheduled(this)}。
 *
 * <p>三个必须知道的边界：
 * <ol>
 *   <li><b>重入保护只在单实例内</b>：{@link ReentrantLock} 按任务编码本地加锁。多实例部署时
 *       每台各跑各的定时（任务本体幂等，重复跑只会让第二台影响数为 0），本版不做跨实例互斥
 *       （见设计文档 §2.3）。</li>
 *   <li><b>手动触发只跑当前店铺</b>：逐租户任务在手动路径下只遍历当前 {@code TenantContext}，
 *       不碰别的店铺；全局任务（{@link JobScope#GLOBAL}）始终全局执行，且只允许平台超管触发。</li>
 *   <li><b>异常不外抛</b>：任一轮失败都记台账 + {@code log.warn}，不打断 Spring 调度器；
 *       手动触发把失败当「执行完成」返回（HTTP 200 + status 3 + error），页面用红标展示。</li>
 * </ol>
 *
 * <p>逐租户循环中途抛异常时整轮记为失败、`affectedCount` 保留已累计值：异常通常是库连不上，
 * 继续跑剩下的店铺没有意义，下一轮幂等重跑即可。
 */
@Component
public class JobRunner {

    private static final Logger log = LoggerFactory.getLogger(JobRunner.class);

    private final JobRunRecorder recorder;
    private final TenantDirectory tenantDirectory;
    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    public JobRunner(JobRunRecorder recorder, TenantDirectory tenantDirectory) {
        this.recorder = recorder;
        this.tenantDirectory = tenantDirectory;
    }

    /** 定时入口：逐租户任务遍历全部启用店铺，全局任务直接跑一次。 */
    public JobResult runScheduled(JobDefinition job) {
        return run(job, JobResult.TRIGGER_SCHEDULED);
    }

    /**
     * 手动入口：逐租户任务只跑当前店铺；全局任务只允许平台超管。
     *
     * @throws BizException 任务正在执行中（1000）或全局任务被非平台超管触发（403）
     */
    @AuditAction(module = OperModules.JOB, action = "job.run-manual", name = "手动执行任务",
            targetType = "job")
    public JobResult runManual(JobDefinition job) {
        if (job.scope() == JobScope.GLOBAL) {
            TenantContext.requirePlatformAdmin("仅平台超管可手动执行该任务");
        }
        JobResult result = run(job, JobResult.TRIGGER_MANUAL);
        // M89 审计：与 M88 台账是两套——台账答「任务跑得怎么样」，审计答「谁按的按钮」
        AuditContext.summary("手动执行「" + result.taskName() + "」，" + (result.failed()
                ? "失败：" + (result.error() == null ? "未知原因" : result.error())
                : "影响 " + result.affectedCount() + " 单"));
        AuditContext.target(null, job.code());
        AuditContext.detail("taskName", result.taskName());
        AuditContext.detail("tenantCount", result.tenantCount());
        AuditContext.detail("affectedCount", result.affectedCount());
        AuditContext.detail("detail", result.detail());
        return result;
    }

    private JobResult run(JobDefinition job, int triggerType) {
        ReentrantLock lock = locks.computeIfAbsent(job.code(), code -> new ReentrantLock());
        if (!lock.tryLock()) {
            throw new BizException(ResultCode.BIZ_ERROR.getCode(), "任务正在执行中，请稍后重试");
        }
        try {
            return execute(job, triggerType);
        } finally {
            lock.unlock();
        }
    }

    private JobResult execute(JobDefinition job, int triggerType) {
        long beginNanos = System.nanoTime();
        LocalDateTime startedAt = LocalDateTime.now();
        int tenantCount = 0;
        int affected = 0;
        String detail = null;
        String error = null;
        int status = JobResult.STATUS_SUCCESS;
        try {
            if (job.scope() == JobScope.GLOBAL) {
                affected = job.runOnce();
                tenantCount = 1;
            } else {
                List<Long> tenantIds = triggerType == JobResult.TRIGGER_MANUAL
                        ? List.of(TenantContext.getTenantId())
                        : tenantDirectory.enabledTenantIds();
                for (Long tenantId : tenantIds) {
                    affected += TenantContext.call(tenantId, job::runOnce);
                    tenantCount++;
                }
            }
            detail = job.detailOf(affected);
        } catch (RuntimeException e) {
            status = JobResult.STATUS_FAILED;
            error = reasonOf(e);
            log.warn("定时任务 {} 执行失败：{}", job.code(), error);
        }
        long durationMs = (System.nanoTime() - beginNanos) / 1_000_000L;
        JobResult result = new JobResult(job.code(), JobCodes.nameOf(job.code()), triggerType, status,
                startedAt, LocalDateTime.now(), durationMs, tenantCount, affected, detail, error);
        recorder.record(result, operatorOf(triggerType));
        return result;
    }

    /** 手动触发取登录用户名，定时任务线程没有登录上下文时记 {@code system}。 */
    private static String operatorOf(int triggerType) {
        if (triggerType != JobResult.TRIGGER_MANUAL) {
            return "system";
        }
        LoginContext.LoginUser user = LoginContext.get();
        return user == null || user.username() == null ? "system" : user.username();
    }

    /** 失败原因：`异常类简名: message`，截断 500 字。 */
    static String reasonOf(Throwable error) {
        String head = error.getClass().getSimpleName();
        String message = error.getMessage();
        String text = message == null || message.isBlank() ? head : head + ": " + message;
        return JobRunRecorder.truncate(text, JobRunRecorder.ERROR_MAX);
    }
}
