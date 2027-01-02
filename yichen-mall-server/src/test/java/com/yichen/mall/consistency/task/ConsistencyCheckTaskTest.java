package com.yichen.mall.consistency.task;

import com.yichen.mall.consistency.dto.ConsistencyViews;
import com.yichen.mall.consistency.service.ConsistencyService;
import com.yichen.mall.framework.job.JobCodes;
import com.yichen.mall.framework.job.JobRunner;
import com.yichen.mall.framework.job.JobScope;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 巡检定时任务（M92）：编码与范围、台账文案、开关关闭时不跑。
 */
class ConsistencyCheckTaskTest {

    private final ConsistencyService service = mock(ConsistencyService.class);

    private final JobRunner runner = mock(JobRunner.class);

    @Test
    void codeAndScopeFollowJobCodes() {
        ConsistencyCheckTask task = new ConsistencyCheckTask(service, runner, true);
        assertEquals(JobCodes.CONSISTENCY_CHECK, task.code());
        assertEquals(JobScope.TENANT, task.scope(), "逐店铺巡检：定时遍历启用店铺，手动只跑当前店铺");
        assertTrue(JobCodes.ALL.contains(task.code()), "台账页按 JobCodes.ALL 出卡片，编码必须登记");
        assertEquals("一致性巡检", JobCodes.nameOf(task.code()));
    }

    @Test
    void detailSaysAllPassedWhenNothingViolates() {
        ConsistencyCheckTask task = new ConsistencyCheckTask(service, runner, true);
        assertEquals("15 项全部通过", task.detailOf(0));
    }

    @Test
    void detailCountsViolatedItemsNotRows() {
        ConsistencyCheckTask task = new ConsistencyCheckTask(service, runner, true);
        assertEquals("发现 3 项异常（明细见「一致性巡检」页）", task.detailOf(3));
    }

    @Test
    void runOnceReturnsViolatedItemCount() {
        // 台账的影响数是「项数」，不是违规行数——行数只有页面上看得到
        when(service.run(null)).thenReturn(new ConsistencyViews.Report(
                LocalDateTime.now(), 12L, 15, 13, 2, 0, List.of()));
        ConsistencyCheckTask task = new ConsistencyCheckTask(service, runner, true);
        assertEquals(2, task.runOnce());
        verify(service).run(null);
    }

    @Test
    void disabledTaskSkipsScheduling() {
        ConsistencyCheckTask task = new ConsistencyCheckTask(service, runner, false);
        task.check();
        verify(runner, never()).runScheduled(any());
    }

    @Test
    void enabledTaskGoesThroughRunner() {
        ConsistencyCheckTask task = new ConsistencyCheckTask(service, runner, true);
        task.check();
        verify(runner).runScheduled(task);
    }
}
