package com.yichen.mall.trade.task;

import com.yichen.mall.framework.job.JobCodes;
import com.yichen.mall.framework.job.JobDefinition;
import com.yichen.mall.framework.job.JobRunner;
import com.yichen.mall.framework.job.JobScope;
import com.yichen.mall.trade.service.OrderService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 发货后自动确认收货任务：发货满 N 天仍未确认的订单转「已完成」并写 {@code finish_time}。
 *
 * <p>判定与抢流转权都在数据库条件更新里完成，多实例部署或买家同时手动确认都不会重复写确认时间；
 * M88 起计时与台账落库交给 {@link JobRunner}。
 */
@Component
public class AutoConfirmTask implements JobDefinition {

    private final OrderService orderService;
    private final JobRunner jobRunner;
    private final int autoConfirmDays;

    public AutoConfirmTask(OrderService orderService, JobRunner jobRunner,
                           @Value("${yichen.mall.order.auto-confirm-days:10}") int autoConfirmDays) {
        this.orderService = orderService;
        this.jobRunner = jobRunner;
        this.autoConfirmDays = autoConfirmDays;
    }

    @Scheduled(fixedDelayString = "${yichen.mall.order.check-interval-ms:60000}")
    public void autoConfirmShippedOrders() {
        jobRunner.runScheduled(this);
    }

    @Override
    public String code() {
        return JobCodes.AUTO_CONFIRM;
    }

    @Override
    public JobScope scope() {
        return JobScope.TENANT;
    }

    @Override
    public int runOnce() {
        return orderService.autoConfirmShippedOrders(autoConfirmDays);
    }

    @Override
    public String detailOf(int affectedCount) {
        return "已自动确认收货 " + affectedCount + " 笔（发货满 " + autoConfirmDays + " 天）";
    }
}
