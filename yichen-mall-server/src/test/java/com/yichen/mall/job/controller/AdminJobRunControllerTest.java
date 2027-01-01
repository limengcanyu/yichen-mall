package com.yichen.mall.job.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.job.JobCodes;
import com.yichen.mall.framework.job.JobResult;
import com.yichen.mall.framework.job.dto.JobRunViews;
import com.yichen.mall.framework.job.service.JobRunService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 台账端点 payload（M88）：四个入口都不改口径，只做参数透传与包装。
 *
 * <p>导出是唯一不走 {@code R<T>} 的入口（CSV 二进制），所以这里顺手钉住响应头。
 */
class AdminJobRunControllerTest {

    private JobRunService jobRunService;
    private AdminJobRunController controller;

    @BeforeEach
    void setUp() {
        jobRunService = mock(JobRunService.class);
        controller = new AdminJobRunController(jobRunService);
    }

    @Test
    void summaryWrapsServiceView() {
        JobRunViews.SummaryView view = new JobRunViews.SummaryView(List.of(),
                new JobRunViews.StatsView(7, 3, 1, 5), LocalDateTime.now());
        when(jobRunService.summary(7)).thenReturn(view);

        R<JobRunViews.SummaryView> response = controller.summary(7);

        assertEquals(0, response.getCode());
        assertSame(view, response.getData());
    }

    @Test
    void pagePassesFiltersThrough() {
        PageResult<JobRunViews.RunView> page = PageResult.of(1L, List.of());
        when(jobRunService.page(any())).thenReturn(page);

        R<PageResult<JobRunViews.RunView>> response =
                controller.page("ORDER_TIMEOUT", 3, 2, 30, 2, 50);

        ArgumentCaptor<JobRunViews.Query> captor = ArgumentCaptor.forClass(JobRunViews.Query.class);
        verify(jobRunService).page(captor.capture());
        JobRunViews.Query query = captor.getValue();
        assertEquals("ORDER_TIMEOUT", query.taskCode());
        assertEquals(3, query.status());
        assertEquals(2, query.triggerType());
        assertEquals(30, query.days());
        assertEquals(2L, query.pageNo());
        assertEquals(50L, query.pageSize());
        assertSame(page, response.getData());
    }

    @Test
    void runDelegatesToService() {
        JobResult result = new JobResult(JobCodes.REFUND_TIMEOUT, "售后超时关闭",
                JobResult.TRIGGER_MANUAL, JobResult.STATUS_SUCCESS, LocalDateTime.now(), LocalDateTime.now(),
                6L, 1, 1, "已关闭超时售后单 1 笔", null);
        when(jobRunService.run(JobCodes.REFUND_TIMEOUT)).thenReturn(result);

        R<JobResult> response = controller.run(JobCodes.REFUND_TIMEOUT);

        assertEquals(0, response.getCode());
        assertEquals(1, response.getData().affectedCount());
    }

    @Test
    void exportStaysCsvBinary() {
        byte[] body = "\uFEFFstartedAt\n".getBytes(StandardCharsets.UTF_8);
        when(jobRunService.export(any())).thenReturn(body);

        ResponseEntity<byte[]> response = controller.export(null, null, null, 7);

        assertArrayEquals(body, response.getBody());
        assertEquals(MediaType.parseMediaType("text/csv;charset=UTF-8"), response.getHeaders().getContentType());
        assertTrue(response.getHeaders().getFirst("Content-Disposition").contains("job-runs"));
    }
}
