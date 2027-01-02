package com.yichen.mall.framework.job;

import java.util.List;

/**
 * 定时任务编码与中文名的唯一常量表（M88）。
 *
 * <p>台账、端点校验、错误文案、管理端下拉都从这里取，禁止各处再写死字符串——
 * 改一个任务名时只改这里，历史流水里的 {@code task_name} 是快照不受影响。
 */
public final class JobCodes {

    /** 订单超时关单（待支付 → 已取消）。 */
    public static final String ORDER_TIMEOUT = "ORDER_TIMEOUT";
    /** 发货超时自动确认收货（已发货 → 已完成）。 */
    public static final String AUTO_CONFIRM = "AUTO_CONFIRM";
    /** 售后待买家退货超时关闭（4 → 9）。 */
    public static final String REFUND_TIMEOUT = "REFUND_TIMEOUT";
    /** 店铺到期停用（status 1 → 0）。 */
    public static final String TENANT_EXPIRE = "TENANT_EXPIRE";
    /** 数据一致性巡检（M92，只读体检：15 项跨表不变量）。 */
    public static final String CONSISTENCY_CHECK = "CONSISTENCY_CHECK";

    /** 台账页展示顺序（固定，未跑过的任务也占一张卡）。 */
    public static final List<String> ALL =
            List.of(ORDER_TIMEOUT, AUTO_CONFIRM, REFUND_TIMEOUT, TENANT_EXPIRE, CONSISTENCY_CHECK);

    private static final List<String> NAMES =
            List.of("订单超时关单", "自动确认收货", "售后超时关闭", "店铺到期停用", "一致性巡检");

    private JobCodes() {
    }

    /** 中文名；未知编码返回 {@code null}，由调用方决定报错还是展示。 */
    public static String nameOf(String code) {
        int index = code == null ? -1 : ALL.indexOf(code);
        return index < 0 ? null : NAMES.get(index);
    }

    /** 是否为已知任务编码。 */
    public static boolean known(String code) {
        return code != null && ALL.contains(code);
    }
}
