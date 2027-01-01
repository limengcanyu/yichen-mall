package com.yichen.mall.trade.task;

import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.framework.tenant.TenantDirectory;
import com.yichen.mall.trade.service.AfterSaleCloseService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 待买家退货超时关闭任务（M86）。与 {@link OrderTimeoutTask} / {@link AutoConfirmTask} 同构：
 * 逐启用租户切换上下文，一轮覆盖所有店铺；单店部署就是 0 号店一轮。
 *
 * <p>阈值本身在 {@code ReturnTimeoutWindow}（{@code <= 0} 关闭该功能，此时编排层 {@code scanned} 恒 0），
 * 这里只负责「什么时候跑」与「跑几个店铺」。
 */
@Component
public class ReturnTimeoutTask {

    private static final Logger log = LoggerFactory.getLogger(ReturnTimeoutTask.class);

    private final AfterSaleCloseService afterSaleCloseService;
    private final TenantDirectory tenantDirectory;

    public ReturnTimeoutTask(AfterSaleCloseService afterSaleCloseService,
                             TenantDirectory tenantDirectory) {
        this.afterSaleCloseService = afterSaleCloseService;
        this.tenantDirectory = tenantDirectory;
    }

    @Scheduled(fixedDelayString = "${yichen.mall.after-sale.check-interval-ms:60000}")
    public void closeTimeoutRefunds() {
        int closed = 0;
        int tenants = 0;
        for (Long tenantId : tenantDirectory.enabledTenantIds()) {
            Map<String, Object> result = TenantContext.call(tenantId,
                    () -> afterSaleCloseService.autoClose(false));
            Object count = result.get("closed");
            if (count instanceof Number number) {
                closed += number.intValue();
            }
            tenants++;
        }
        if (closed > 0) {
            log.info("已自动关闭超时售后单 {} 笔（{} 个店铺）", closed, tenants);
        }
    }
}
