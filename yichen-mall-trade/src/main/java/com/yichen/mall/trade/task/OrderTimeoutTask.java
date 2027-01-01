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
 * 超时订单定时关闭任务：待支付订单超过阈值转「已取消」，并回补库存、退券、退积分。
 *
 * <p>M88 起只保留「一个店铺跑一次」的业务逻辑，计时、逐店铺遍历与台账落库都在
 * {@link JobRunner} 里——{@code @Scheduled} 方法体退化成一行。
 */
@Component
public class OrderTimeoutTask implements JobDefinition {

    private final OrderService orderService;
    private final JobRunner jobRunner;
    private final int timeoutMinutes;

    public OrderTimeoutTask(OrderService orderService, JobRunner jobRunner,
                            @Value("${yichen.mall.order.timeout-minutes:30}") int timeoutMinutes) {
        this.orderService = orderService;
        this.jobRunner = jobRunner;
        this.timeoutMinutes = timeoutMinutes;
    }

    @Scheduled(fixedDelayString = "${yichen.mall.order.check-interval-ms:60000}")
    public void cancelTimeoutOrders() {
        jobRunner.runScheduled(this);
    }

    @Override
    public String code() {
        return JobCodes.ORDER_TIMEOUT;
    }

    @Override
    public JobScope scope() {
        return JobScope.TENANT;
    }

    @Override
    public int runOnce() {
        return orderService.cancelTimeoutOrders(timeoutMinutes);
    }

    @Override
    public String detailOf(int affectedCount) {
        return "已关闭超时订单 " + affectedCount + " 笔（超时 " + timeoutMinutes + " 分钟）";
    }
}
