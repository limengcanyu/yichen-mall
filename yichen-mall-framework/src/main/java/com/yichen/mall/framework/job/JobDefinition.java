package com.yichen.mall.framework.job;

/**
 * 定时任务契约（M88）：任务本体只描述「在当前租户上下文里跑一次、影响几单」。
 *
 * <p>计时、逐租户遍历、失败捕获、台账落库、重入保护全部在 {@link JobRunner} 里，
 * 任务实现类保持原样——{@code @Scheduled} 方法体只剩一行 {@code runner.runScheduled(this)}。
 *
 * <p><b>任务必须幂等</b>：多实例部署时每个实例都会触发，重复执行只能让第二台影响数为 0，
 * 不能重复扣库存或重复退款（关单/确认收货/关售后都由条件 UPDATE 抢流转权）。
 */
public interface JobDefinition {

    /** 任务编码，取 {@link JobCodes} 中的常量。 */
    String code();

    /** 执行范围。 */
    JobScope scope();

    /**
     * 在当前租户上下文内执行一次。
     *
     * <p>逐租户任务由 {@link JobRunner} 用 {@code TenantContext.call} 包裹后调用，
     * 因此这里可以直接用不带 tenant 条件的 SQL / wrapper（租户插件会补）。
     *
     * @return 影响单数（0 表示本轮无事可做，不是失败）
     */
    int runOnce();

    /**
     * 一行摘要文案，如「已关闭超时订单 3 笔（超时 30 分钟）」。
     *
     * <p>成功时写进 {@code last_detail} 与流水 {@code detail}；默认实现够用，
     * 需要交代阈值的任务自行覆写。
     */
    default String detailOf(int affectedCount) {
        return "影响 " + affectedCount + " 单";
    }
}
