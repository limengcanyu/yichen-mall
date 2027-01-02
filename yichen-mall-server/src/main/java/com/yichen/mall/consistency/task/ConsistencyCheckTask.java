package com.yichen.mall.consistency.task;

import com.yichen.mall.consistency.dto.ConsistencyViews;
import com.yichen.mall.consistency.service.ConsistencyService;
import com.yichen.mall.framework.job.JobCodes;
import com.yichen.mall.framework.job.JobDefinition;
import com.yichen.mall.framework.job.JobRunner;
import com.yichen.mall.framework.job.JobScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 一致性巡检定时任务（M92）：每 6 小时对每个启用店铺跑一遍 15 项体检。
 *
 * <p>台账接入 M88：{@code affectedCount} 记「发现违规的项数」（不是违规行数——
 * 行数在页面上，台账只需要「这一轮有没有事」），{@code detail} 给一句人话。
 *
 * <p>任务只读，天然幂等：多实例重复跑只会多两条台账，不会重复扣库存或重复退款。
 * 但**异常项名单不进 detail**：{@code runOnce()} 只能返回数字，把最近一次报告塞进字段在
 * 逐店铺循环里会被后一家店覆盖，容易写出「台账显示的是别人家」的错数据。
 */
@Component
public class ConsistencyCheckTask implements JobDefinition {

    private static final Logger log = LoggerFactory.getLogger(ConsistencyCheckTask.class);

    private final ConsistencyService consistencyService;
    private final JobRunner jobRunner;
    private final boolean enabled;

    public ConsistencyCheckTask(ConsistencyService consistencyService, JobRunner jobRunner,
                                @Value("${yichen.mall.consistency.enabled:true}") boolean enabled) {
        this.consistencyService = consistencyService;
        this.jobRunner = jobRunner;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${yichen.mall.consistency.interval-ms:21600000}")
    public void check() {
        if (!enabled) {
            log.debug("一致性巡检已关闭（yichen.mall.consistency.enabled=false），跳过本轮");
            return;
        }
        jobRunner.runScheduled(this);
    }

    @Override
    public String code() {
        return JobCodes.CONSISTENCY_CHECK;
    }

    @Override
    public JobScope scope() {
        return JobScope.TENANT;
    }

    @Override
    public int runOnce() {
        ConsistencyViews.Report report = consistencyService.run(null);
        return report.violated();
    }

    @Override
    public String detailOf(int affectedCount) {
        if (affectedCount <= 0) {
            return "15 项全部通过";
        }
        return "发现 " + affectedCount + " 项异常（明细见「一致性巡检」页）";
    }
}
