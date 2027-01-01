package com.yichen.mall.framework.job;

import com.yichen.mall.framework.job.entity.JobRun;
import com.yichen.mall.framework.job.mapper.JobRunMapper;
import com.yichen.mall.framework.job.mapper.JobStateMapper;
import com.yichen.mall.framework.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 台账落库语义（M88）：state 永远写、流水只在「手动 / 失败 / 有影响」时写。
 *
 * <p>流水表不是全量执行日志，所以这里重点锁两件事：空跑的定时成功**一行流水都不能写**，
 * 以及超长摘要按字符截断（不按字节，免得中文被切半）。
 */
class JobRunRecorderTest {

    private JobStateMapper stateMapper;
    private JobRunMapper runMapper;
    private JobRunRecorder recorder;

    @BeforeEach
    void setUp() {
        stateMapper = mock(JobStateMapper.class);
        runMapper = mock(JobRunMapper.class);
        recorder = new JobRunRecorder(stateMapper, runMapper);
        when(stateMapper.updateRun(anyString(), anyString(), anyInt(), anyInt(), any(), any(), anyLong(),
                anyInt(), anyInt(), any(), any(), anyInt())).thenReturn(1);
        when(stateMapper.insertIgnore(anyLong(), anyString(), anyString(), any())).thenReturn(1);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void emptyScheduledRunOnlyTouchesState() {
        TenantContext.setTenantId(0L);

        recorder.record(result(JobResult.TRIGGER_SCHEDULED, JobResult.STATUS_SUCCESS, 0,
                "已关闭超时订单 0 笔", null), "system");

        verify(stateMapper).updateRun(eq(JobCodes.ORDER_TIMEOUT), eq("订单超时关单"),
                eq(JobResult.TRIGGER_SCHEDULED), eq(JobResult.STATUS_SUCCESS), any(), any(), anyLong(),
                eq(1), eq(0), eq("已关闭超时订单 0 笔"), eq(null), eq(0));
        verify(runMapper, never()).insert(any(JobRun.class));
    }

    @Test
    void manualEmptyRunWritesRunWithFallbackOperator() {
        TenantContext.setTenantId(2L);

        recorder.record(result(JobResult.TRIGGER_MANUAL, JobResult.STATUS_SUCCESS, 0,
                "已关闭超时订单 0 笔", null), "  ");

        ArgumentCaptor<JobRun> captor = ArgumentCaptor.forClass(JobRun.class);
        verify(runMapper).insert(captor.capture());
        JobRun run = captor.getValue();
        assertEquals(JobResult.TRIGGER_MANUAL, run.getTriggerType());
        assertEquals("system", run.getOperator());
        assertEquals(2L, run.getTenantId());
    }

    @Test
    void affectedRunIsRecordedEvenWhenScheduled() {
        recorder.record(result(JobResult.TRIGGER_SCHEDULED, JobResult.STATUS_SUCCESS, 3,
                "已关闭超时订单 3 笔", null), "system");

        ArgumentCaptor<JobRun> captor = ArgumentCaptor.forClass(JobRun.class);
        verify(runMapper).insert(captor.capture());
        assertEquals(3, captor.getValue().getAffectedCount());
        assertEquals("已关闭超时订单 3 笔", captor.getValue().getDetail());
    }

    @Test
    void failureIsRecordedAndErrorIsTruncated() {
        String longError = "x".repeat(JobRunRecorder.ERROR_MAX + 100);

        recorder.record(result(JobResult.TRIGGER_SCHEDULED, JobResult.STATUS_FAILED, 0, null, longError),
                "system");

        ArgumentCaptor<JobRun> captor = ArgumentCaptor.forClass(JobRun.class);
        verify(runMapper).insert(captor.capture());
        JobRun run = captor.getValue();
        assertEquals(JobRunRecorder.ERROR_MAX, run.getError().length());
        assertEquals(JobResult.STATUS_FAILED, run.getStatus());
        verify(stateMapper).updateRun(eq(JobCodes.ORDER_TIMEOUT), anyString(), eq(JobResult.TRIGGER_SCHEDULED),
                eq(JobResult.STATUS_FAILED), any(), any(), anyLong(), eq(1), eq(0), eq(null), anyString(), eq(1));
    }

    @Test
    void firstRunInsertsPlaceholderThenUpdates() {
        when(stateMapper.updateRun(anyString(), anyString(), anyInt(), anyInt(), any(), any(), anyLong(),
                anyInt(), anyInt(), any(), any(), anyInt())).thenReturn(0, 1);
        TenantContext.setTenantId(0L);

        recorder.record(result(JobResult.TRIGGER_SCHEDULED, JobResult.STATUS_SUCCESS, 0,
                "已关闭超时订单 0 笔", null), "system");

        verify(stateMapper).insertIgnore(eq(0L), eq(JobCodes.ORDER_TIMEOUT), eq("订单超时关单"),
                any(LocalDateTime.class));
        verify(stateMapper, times(2)).updateRun(anyString(), anyString(), anyInt(), anyInt(), any(), any(),
                anyLong(), anyInt(), anyInt(), any(), any(), anyInt());
    }

    @Test
    void truncateKeepsNullAndCutsByChar() {
        assertNull(JobRunRecorder.truncate(null, 10));
        assertEquals("abc", JobRunRecorder.truncate("abc", 10));
        assertEquals("abcd", JobRunRecorder.truncate("abcdefg", 4));
    }

    @Test
    void detailIsTruncatedToDetailMax() {
        String longDetail = "y".repeat(JobRunRecorder.DETAIL_MAX + 50);

        recorder.record(result(JobResult.TRIGGER_MANUAL, JobResult.STATUS_SUCCESS, 1, longDetail, null),
                "admin");

        ArgumentCaptor<JobRun> captor = ArgumentCaptor.forClass(JobRun.class);
        verify(runMapper).insert(captor.capture());
        assertEquals(JobRunRecorder.DETAIL_MAX, captor.getValue().getDetail().length());
        assertNull(captor.getValue().getError());
    }

    private static JobResult result(int triggerType, int status, int affected, String detail, String error) {
        LocalDateTime now = LocalDateTime.now();
        return new JobResult(JobCodes.ORDER_TIMEOUT, "订单超时关单", triggerType, status, now, now, 12L, 1,
                affected, detail, error);
    }
}
