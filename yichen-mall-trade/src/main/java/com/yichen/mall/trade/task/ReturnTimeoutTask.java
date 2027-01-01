package com.yichen.mall.trade.task;

import com.yichen.mall.framework.job.JobCodes;
import com.yichen.mall.framework.job.JobDefinition;
import com.yichen.mall.framework.job.JobRunner;
import com.yichen.mall.framework.job.JobScope;
import com.yichen.mall.trade.service.AfterSaleCloseService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 待买家退货超时关闭任务（M86）：{@code 4 → 9}，只释放额度与名额，不动库存与资金。
 *
 * <p>阈值本身在 {@code ReturnTimeoutWindow}（{@code <= 0} 关闭该功能，此时编排层 {@code scanned} 恒 0），
 * 这里只负责「一个店铺跑一次」；何时跑、跑几个店铺、台账怎么记由 {@link JobRunner} 决定。
 */
@Component
public class ReturnTimeoutTask implements JobDefinition {

    private final AfterSaleCloseService afterSaleCloseService;
    private final JobRunner jobRunner;

    public ReturnTimeoutTask(AfterSaleCloseService afterSaleCloseService, JobRunner jobRunner) {
        this.afterSaleCloseService = afterSaleCloseService;
        this.jobRunner = jobRunner;
    }

    @Scheduled(fixedDelayString = "${yichen.mall.after-sale.check-interval-ms:60000}")
    public void closeTimeoutRefunds() {
        jobRunner.runScheduled(this);
    }

    @Override
    public String code() {
        return JobCodes.REFUND_TIMEOUT;
    }

    @Override
    public JobScope scope() {
        return JobScope.TENANT;
    }

    @Override
    public int runOnce() {
        Map<String, Object> result = afterSaleCloseService.autoClose(false);
        Object closed = result.get("closed");
        return closed instanceof Number number ? number.intValue() : 0;
    }

    @Override
    public String detailOf(int affectedCount) {
        return "已关闭超时售后单 " + affectedCount + " 笔";
    }
}
