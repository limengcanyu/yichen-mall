package com.yichen.mall.trade.task;

import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.framework.tenant.TenantDirectory;
import com.yichen.mall.trade.service.OrderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 超时订单定时关闭任务。MVP 用轮询兜底，后期可换 Redis 过期键/延迟队列。
 *
 * <p>多租户：逐启用租户切换上下文执行，一次轮询覆盖所有店铺；单店部署就是 0 号店一轮。
 */
@Component
public class OrderTimeoutTask {

    private static final Logger log = LoggerFactory.getLogger(OrderTimeoutTask.class);

    private final OrderService orderService;
    private final TenantDirectory tenantDirectory;
    private final int timeoutMinutes;

    public OrderTimeoutTask(OrderService orderService, TenantDirectory tenantDirectory,
                            @Value("${yichen.mall.order.timeout-minutes:30}") int timeoutMinutes) {
        this.orderService = orderService;
        this.tenantDirectory = tenantDirectory;
        this.timeoutMinutes = timeoutMinutes;
    }

    @Scheduled(fixedDelayString = "${yichen.mall.order.check-interval-ms:60000}")
    public void cancelTimeoutOrders() {
        int count = 0;
        int tenants = 0;
        for (Long tenantId : tenantDirectory.enabledTenantIds()) {
            count += TenantContext.call(tenantId, () -> orderService.cancelTimeoutOrders(timeoutMinutes));
            tenants++;
        }
        if (count > 0) {
            log.info("已自动关闭超时订单 {} 笔（超时阈值 {} 分钟，{} 个店铺）", count, timeoutMinutes, tenants);
        }
    }
}
