package com.yichen.mall.framework.job.service;

import com.yichen.mall.common.api.PageResult;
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
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 台账查询（M88）：四张卡固定顺序、区间只认 1/7/30、导出 10 列且超限拒绝。
 *
 * <p>卡片的 {@code successRate} 来自累计计数而不是流水行数——流水只记「有事的那几次」，
 * 拿它算成功率会把「跑了一千次全空跑」显示成 100% 失败。
 */
class JobRunServiceTest {

    private JobStateMapper stateMapper;
    private JobRunMapper runMapper;
    private JobRunner jobRunner;
    private FakeJob orderJob;
    private JobRunService service;

    @BeforeEach
    void setUp() {
        initTableInfo(JobRun.class);
        stateMapper = mock(JobStateMapper.class);
        runMapper = mock(JobRunMapper.class);
        jobRunner = mock(JobRunner.class);
        orderJob = new FakeJob(JobCodes.ORDER_TIMEOUT, JobScope.TENANT);
        service = new JobRunService(stateMapper, runMapper, jobRunner, List.of(orderJob));
    }

    @Test
    void summaryKeepsCardsInFixedOrderWithEmptyCards() {
        JobState state = new JobState();
        state.setTaskCode(JobCodes.ORDER_TIMEOUT);
        state.setTaskName("订单超时关单");
        state.setLastTriggerType(1);
        state.setLastStatus(2);
        state.setLastAffectedCount(3);
        state.setLastDetail("已关闭超时订单 3 笔");
        state.setTotalRuns(10L);
        state.setFailedRuns(1L);
        state.setConsecutiveFailures(0);
        when(stateMapper.selectList(any())).thenReturn(List.of(state));
        when(runMapper.statsSince(any())).thenReturn(new JobRunMapper.StatsRow(3L, 1L, 5L));

        JobRunViews.SummaryView view = service.summary(5);

        assertEquals(JobCodes.ALL,
                view.cards().stream().map(JobRunViews.CardView::taskCode).toList());
        assertEquals(5, view.cards().size());
        assertEquals("订单超时关单", view.cards().get(0).taskName());
        assertTrue(view.cards().get(0).hasRun());
        assertEquals(10L, view.cards().get(0).totalRuns());
        assertEquals(1L, view.cards().get(0).failedRuns());
        assertEquals(new BigDecimal("90.0"), view.cards().get(0).successRate());
        assertEquals("已关闭超时订单 3 笔", view.cards().get(0).lastDetail());
        assertFalse(view.cards().get(1).hasRun());
        assertNull(view.cards().get(1).successRate());
        assertEquals(JobScope.GLOBAL.getCode(), view.cards().get(3).scope());
        // 第五张是 M92 的一致性巡检，未跑过时同样给空卡
        assertEquals(JobCodes.CONSISTENCY_CHECK, view.cards().get(4).taskCode());
        assertFalse(view.cards().get(4).hasRun());
        assertEquals(7, view.stats().days());
        assertEquals(3L, view.stats().runs());
        assertEquals(1L, view.stats().failures());
        assertEquals(5L, view.stats().affected());
    }

    @Test
    void zeroRunsGivesNullRateInsteadOfDividingByZero() {
        JobState state = new JobState();
        state.setTaskCode(JobCodes.ORDER_TIMEOUT);
        state.setTotalRuns(0L);
        state.setFailedRuns(0L);
        state.setConsecutiveFailures(2);
        when(stateMapper.selectList(any())).thenReturn(List.of(state));
        when(runMapper.statsSince(any())).thenReturn(new JobRunMapper.StatsRow(0L, 0L, 0L));

        JobRunViews.SummaryView view = service.summary(7);

        assertTrue(view.cards().get(0).hasRun());
        assertNull(view.cards().get(0).successRate());
        assertEquals(2, view.cards().get(0).consecutiveFailures());
    }

    @Test
    void daysOnlyAcceptsOneSevenThirty() {
        when(stateMapper.selectList(any())).thenReturn(List.of());
        when(runMapper.statsSince(any())).thenReturn(new JobRunMapper.StatsRow(0L, 0L, 0L));

        assertEquals(7, service.summary(0).stats().days());
        assertEquals(7, service.summary(14).stats().days());
        assertEquals(1, service.summary(1).stats().days());
        assertEquals(30, service.summary(30).stats().days());
    }

    @Test
    void pageUnknownTaskCodeRejected() {
        BizException error = assertThrows(BizException.class, () -> service.page(query("NOPE", null, null)));

        assertEquals("未知的任务编码", error.getMessage());
        verify(runMapper, never()).selectPage(any(), any());
    }

    @Test
    void pageMapsRowsToViews() {
        JobRun run = run(JobResult.STATUS_FAILED, 5);
        doReturn(pageOf(run)).when(runMapper).selectPage(any(), any());

        PageResult<JobRunViews.RunView> result = service.page(query(" ORDER_TIMEOUT ", 3, 1));

        assertEquals(1L, result.getTotal());
        JobRunViews.RunView view = result.getRecords().get(0);
        assertEquals(JobCodes.ORDER_TIMEOUT, view.taskCode());
        assertEquals(3, view.status());
        assertEquals("IllegalStateException: boom", view.error());
    }

    /** 单测没有 Spring，Lambda 列名要靠 TableInfo 才解析得出来（否则 getSqlSegment 会抛 MPE）。 */
    private static void initTableInfo(Class<?> entity) {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), entity);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageOrdersByStartedAtDesc() {
        JobRun run = run(JobResult.STATUS_SUCCESS, 1);
        doReturn(pageOf(run)).when(runMapper).selectPage(any(), any());
        ArgumentCaptor<Wrapper<JobRun>> captor = ArgumentCaptor.forClass(Wrapper.class);

        service.page(query(null, null, null));

        verify(runMapper).selectPage(any(), captor.capture());
        String sql = captor.getValue().getSqlSegment().toLowerCase();
        assertTrue(sql.contains("order by"), sql);
        assertTrue(sql.contains("desc"), sql);
    }

    @Test
    void exportRejectsTooManyRows() {
        doReturn((long) JobRunService.MAX_EXPORT_ROWS + 1).when(runMapper).selectCount(any());

        BizException error = assertThrows(BizException.class, () -> service.export(query(null, null, null)));

        assertTrue(error.getMessage().contains("20000"));
    }

    @Test
    void exportWritesTenColumnsWithBomAndFailurePrefix() {
        JobRun run = run(JobResult.STATUS_FAILED, 2);
        doReturn(1L).when(runMapper).selectCount(any());
        doReturn(List.of(run)).when(runMapper).selectList(any());

        String csv = new String(service.export(query(null, null, null)), StandardCharsets.UTF_8);

        assertTrue(csv.startsWith("\uFEFF"));
        String[] lines = csv.substring(1).split("\n");
        assertEquals("startedAt,taskCode,taskName,triggerType,status,durationMs,tenantCount,"
                + "affectedCount,operator,message", lines[0]);
        assertEquals(10, lines[0].split(",").length);
        assertTrue(lines[1].contains(",失败,"));
        assertTrue(lines[1].contains("失败: IllegalStateException: boom"));
    }

    @Test
    void exportQuotesCellsContainingComma() {
        JobRun run = run(JobResult.STATUS_SUCCESS, 1);
        run.setDetail("影响 1 单, 含逗号");
        doReturn(1L).when(runMapper).selectCount(any());
        doReturn(List.of(run)).when(runMapper).selectList(any());

        String csv = new String(service.export(query(null, null, null)), StandardCharsets.UTF_8);

        assertTrue(csv.contains("\"影响 1 单, 含逗号\""));
    }

    @Test
    void runDelegatesToRunner() {
        JobResult expected = new JobResult(JobCodes.ORDER_TIMEOUT, "订单超时关单", JobResult.TRIGGER_MANUAL,
                JobResult.STATUS_SUCCESS, LocalDateTime.now(), LocalDateTime.now(), 3L, 1, 0, "影响 0 单", null);
        when(jobRunner.runManual(any())).thenReturn(expected);

        assertSame(expected, service.run(JobCodes.ORDER_TIMEOUT));
        verify(jobRunner).runManual(orderJob);
    }

    @Test
    void runUnknownTaskCodeRejected() {
        BizException error = assertThrows(BizException.class, () -> service.run("NOPE"));

        assertEquals("未知的任务编码", error.getMessage());
        verify(jobRunner, never()).runManual(any());
    }

    private static JobRunViews.Query query(String taskCode, Integer status, Integer triggerType) {
        return new JobRunViews.Query(taskCode, status, triggerType, 7, 1, 20);
    }

    private static JobRun run(int status, int affected) {
        JobRun run = new JobRun();
        run.setId(1L);
        run.setTaskCode(JobCodes.ORDER_TIMEOUT);
        run.setTaskName("订单超时关单");
        run.setTriggerType(JobResult.TRIGGER_MANUAL);
        run.setStatus(status);
        run.setStartedAt(LocalDateTime.now());
        run.setFinishedAt(LocalDateTime.now());
        run.setDurationMs(8);
        run.setTenantCount(1);
        run.setAffectedCount(affected);
        run.setOperator("admin");
        if (status == JobResult.STATUS_FAILED) {
            run.setError("IllegalStateException: boom");
        } else {
            run.setDetail("影响 " + affected + " 单");
        }
        return run;
    }

    private static com.baomidou.mybatisplus.extension.plugins.pagination.Page<JobRun> pageOf(JobRun run) {
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<JobRun> page =
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 20);
        page.setRecords(List.of(run));
        page.setTotal(1L);
        return page;
    }

    /** 只用来验证 run 委派的最小任务。 */
    private static final class FakeJob implements JobDefinition {

        private final String code;
        private final JobScope scope;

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
            return 0;
        }
    }
}
