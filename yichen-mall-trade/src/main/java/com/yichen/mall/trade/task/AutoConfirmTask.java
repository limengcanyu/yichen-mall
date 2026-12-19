package com.yichen.mall.trade.task;

import com.yichen.mall.trade.service.OrderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 发货后自动确认收货任务：发货满 N 天仍未确认的订单转「已完成」。
 *
 * <p>与超时关单共用轮询间隔；判定与抢流转权都在数据库条件更新里完成，
 * 多实例部署或买家同时手动确认都不会重复写确认时间。
 */
@Component
public class AutoConfirmTask {

    private static final Logger log = LoggerFactory.getLogger(AutoConfirmTask.class);

    private final OrderService orderService;
    private final int autoConfirmDays;

    public AutoConfirmTask(OrderService orderService,
                           @Value("${yichen.mall.order.auto-confirm-days:10}") int autoConfirmDays) {
        this.orderService = orderService;
        this.autoConfirmDays = autoConfirmDays;
    }

    @Scheduled(fixedDelayString = "${yichen.mall.order.check-interval-ms:60000}")
    public void autoConfirmShippedOrders() {
        int count = orderService.autoConfirmShippedOrders(autoConfirmDays);
        if (count > 0) {
            log.info("已自动确认收货 {} 笔（发货满 {} 天）", count, autoConfirmDays);
        }
    }
}
