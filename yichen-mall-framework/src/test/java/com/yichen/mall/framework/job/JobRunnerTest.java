package com.yichen.mall.framework.job;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.framework.tenant.TenantDirectory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 执行编排（M88）：谁会被跑、跑几次、失败怎么记、重入怎么拒。
 *
 * <p>四个边界都在这里钉死：定时逐店铺、手动只当前店铺、全局任务只平台超管、异常不外抛。
 */
class JobRunnerTest {

    private JobRunRecorder recorder;
    private TenantDirectory directory;
    private JobRunner runner;

    @BeforeEach
    void setUp() {
        recorder = mock(JobRunRecorder.class);
        directory = mock(TenantDirectory.class);
        runner = new JobRunner(recorder, directory);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void scheduledTenantJobRunsOnceForEachEnabledTenant() {
        when(directory.enabledTenantIds()).thenReturn(List.of(0L, 2L));
        FakeJob job = new FakeJob(JobCodes.ORDER_TIMEOUT, JobScope.TENANT);
        job.affected = 2;

        JobResult result = runner.runScheduled(job);

        assertEquals(List.of(0L, 2L), job.tenants);
        assertEquals(2, result.tenantCount());
        assertEquals(4, result.affectedCount());
        assertEquals(JobResult.TRIGGER_SCHEDULED, result.triggerType());
        assertEquals(JobResult.STATUS_SUCCESS, result.status());
        assertEquals("订单超时关单", result.taskName());
        assertNull(result.error());
        verify(recorder).record(any(JobResult.class), eq("system"));
    }

    @Test
    void scheduledGlobalJobRunsOnceWithoutTouchingDirectory() {
        FakeJob job = new FakeJob(JobCodes.TENANT_EXPIRE, JobScope.GLOBAL);
        job.affected = 1;

        JobResult result = runner.runScheduled(job);

        verify(directory, never()).enabledTenantIds();
        assertEquals(1, job.tenants.size());
        assertEquals(1, result.tenantCount());
        assertEquals(1, result.affectedCount());
    }

    @Test
    void manualTenantJobOnlyRunsCurrentTenant() {
        TenantContext.setTenantId(2L);
        when(directory.enabledTenantIds()).thenReturn(List.of(0L, 2L, 3L));
        FakeJob job = new FakeJob(JobCodes.REFUND_TIMEOUT, JobScope.TENANT);

        JobResult result = runner.runManual(job);

        assertEquals(List.of(2L), job.tenants);
        assertEquals(1, result.tenantCount());
        assertEquals(JobResult.TRIGGER_MANUAL, result.triggerType());
        verify(directory, never()).enabledTenantIds();
    }

    @Test
    void manualGlobalJobRejectedForSubTenant() {
        TenantContext.setTenantId(2L);
        FakeJob job = new FakeJob(JobCodes.TENANT_EXPIRE, JobScope.GLOBAL);

        BizException error = assertThrows(BizException.class, () -> runner.runManual(job));

        assertEquals(ResultCode.FORBIDDEN.getCode(), error.getCode());
        assertEquals("仅平台超管可手动执行该任务", error.getMessage());
        assertTrue(job.tenants.isEmpty());
        verifyNoInteractions(recorder);
    }

    @Test
    void manualGlobalJobAllowedForPlatformTenant() {
        TenantContext.setTenantId(TenantContext.DEFAULT_TENANT_ID);
        FakeJob job = new FakeJob(JobCodes.TENANT_EXPIRE, JobScope.GLOBAL);

        JobResult result = runner.runManual(job);

        assertEquals(JobResult.TRIGGER_MANUAL, result.triggerType());
        assertEquals(1, result.tenantCount());
    }

    @Test
    void failureIsRecordedAndNotThrown() {
        when(directory.enabledTenantIds()).thenReturn(List.of(0L));
        FakeJob job = new FakeJob(JobCodes.AUTO_CONFIRM, JobScope.TENANT);
        job.error = new IllegalStateException("数据库连接断开");

        JobResult result = runner.runScheduled(job);

        assertEquals(JobResult.STATUS_FAILED, result.status());
        assertEquals("IllegalStateException: 数据库连接断开", result.error());
        assertNull(result.detail());
        verify(recorder).record(any(JobResult.class), eq("system"));
    }

    @Test
    void failureWithoutMessageUsesClassNameOnly() {
        when(directory.enabledTenantIds()).thenReturn(List.of(0L));
        FakeJob job = new FakeJob(JobCodes.AUTO_CONFIRM, JobScope.TENANT);
        job.error = new IllegalStateException();

        JobResult result = runner.runScheduled(job);

        assertEquals("IllegalStateException", result.error());
    }

    @Test
    void failureMidwayKeepsAccumulatedAffected() {
        when(directory.enabledTenantIds()).thenReturn(List.of(0L, 2L));
        FakeJob job = new FakeJob(JobCodes.AUTO_CONFIRM, JobScope.TENANT);
        job.affected = 1;
        job.failAtCall = 2;
        job.error = new IllegalStateException("第二个店铺失败");

        JobResult result = runner.runScheduled(job);

        assertEquals(JobResult.STATUS_FAILED, result.status());
        assertEquals(1, result.affectedCount());
        assertEquals(1, result.tenantCount());
    }

    @Test
    void reentryIsRejectedWhileRunning() throws Exception {
        when(directory.enabledTenantIds()).thenReturn(List.of(0L));
        FakeJob job = new FakeJob(JobCodes.ORDER_TIMEOUT, JobScope.TENANT);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        job.during = () -> {
            entered.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        ExecutorService pool = Executors.newSingleThreadExecutor();
        AtomicReference<JobResult> first = new AtomicReference<>();
        try {
            pool.submit(() -> first.set(runner.runScheduled(job)));
            assertTrue(entered.await(5, TimeUnit.SECONDS));

            BizException error = assertThrows(BizException.class, () -> runner.runManual(job));

            assertEquals("任务正在执行中，请稍后重试", error.getMessage());
        } finally {
            release.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
        assertEquals(JobResult.STATUS_SUCCESS, first.get().status());
    }

    @Test
    void reasonOfFormatsAndKeepsMessage() {
        assertEquals("BizException: boom", JobRunner.reasonOf(new BizException("boom")));
        assertEquals("NullPointerException", JobRunner.reasonOf(new NullPointerException()));
    }

    /** 可编排的假任务：记录每次执行所在租户，可按调用序号失败。 */
    private static final class FakeJob implements JobDefinition {

        private final String code;
        private final JobScope scope;
        private final List<Long> tenants = new CopyOnWriteArrayList<>();
        private int affected;
        private RuntimeException error;
        private Runnable during;
        private int failAtCall = -1;
        private int calls;

        FakeJob(String code, JobScope scope) {
            this.code = code;
            this.scope = scope;
        }

        @Override
        public String code() {
            return code;
        }

        @Override
        public JobScope scope() {
            return scope;
        }

        @Override
        public int runOnce() {
            tenants.add(TenantContext.getTenantId());
            calls++;
            if (during != null) {
                during.run();
            }
            if (error != null && (failAtCall <= 0 || calls == failAtCall)) {
                throw error;
            }
            return affected;
        }
    }
}
