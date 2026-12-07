package com.yichen.mall.trade.task;

import com.yichen.mall.trade.service.OrderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 超时订单定时关闭任务。MVP 用轮询兜底，后期可换 Redis 过期键/延迟队列。
 */
@Component
public class OrderTimeoutTask {

    private static final Logger log = LoggerFactory.getLogger(OrderTimeoutTask.class);

    private final OrderService orderService;
    private final int timeoutMinutes;

    public OrderTimeoutTask(OrderService orderService,
                            @Value("${yichen.mall.order.timeout-minutes:30}") int timeoutMinutes) {
        this.orderService = orderService;
        this.timeoutMinutes = timeoutMinutes;
    }

    @Scheduled(fixedDelayString = "${yichen.mall.order.check-interval-ms:60000}")
    public void cancelTimeoutOrders() {
        int count = orderService.cancelTimeoutOrders(timeoutMinutes);
        if (count > 0) {
            log.info("已自动关闭超时订单 {} 笔（超时阈值 {} 分钟）", count, timeoutMinutes);
        }
    }
}
