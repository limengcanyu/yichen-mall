package com.yichen.mall.tenant.support;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 店铺到期口径（M42）：到期判断与剩余天数只有这一份实现。
 *
 * <p>管理端列表、跨店看板与续期预览都必须调这里，避免「页面显示还剩 2 天、接口算成 3 天」。
 */
public final class TenantExpiry {

    /** 一天的秒数，用于把剩余时间向上取整到天。 */
    private static final double SECONDS_PER_DAY = 86_400d;

    private TenantExpiry() {
    }

    /** 是否已到期：到期时间为空（长期）恒为 false。 */
    public static boolean expired(LocalDateTime expireAt, LocalDateTime now) {
        return expireAt != null && !expireAt.isAfter(now);
    }

    /**
     * 距到期剩余天数：长期返回 {@code null}，已到期返回 0，其余按剩余时长**向上取整**到天
     * （还剩 3 小时算 1 天，明天此刻到期算 1 天）。
     */
    public static Integer daysLeft(LocalDateTime expireAt, LocalDateTime now) {
        if (expireAt == null) {
            return null;
        }
        if (expired(expireAt, now)) {
            return 0;
        }
        long seconds = Duration.between(now, expireAt).getSeconds();
        return (int) Math.ceil(seconds / SECONDS_PER_DAY);
    }

    /**
     * 是否「即将到期」：尚未到期且剩余天数不超过阈值。
     *
     * @param withinDays 提醒阈值（天），{@code <= 0} 关闭提醒
     */
    public static boolean expiringSoon(LocalDateTime expireAt, LocalDateTime now, int withinDays) {
        if (withinDays <= 0 || expireAt == null || expired(expireAt, now)) {
            return false;
        }
        Integer left = daysLeft(expireAt, now);
        return left != null && left <= withinDays;
    }
}
