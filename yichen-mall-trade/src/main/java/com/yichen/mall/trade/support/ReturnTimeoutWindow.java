package com.yichen.mall.trade.support;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * 待买家退货时限（M86）：退货退款/换货审核通过进入「4 待买家退货」后，买家要在 N 天内寄回并填单号，
 * 逾时由定时任务或管理端手动清理转「9 已超时关闭」。
 *
 * <p>口径（M86 设计文档 §4）：
 * <ul>
 *   <li>锚点是 {@code oms_refund.audit_time}（商家同意、进入 4 的时刻），历史脏数据兜 {@code updated_at}。</li>
 *   <li>到期日按**自然日**：{@code 锚点日期 + N 天}；<b>到期日当天仍可操作</b>，滞期 ≥ 1 天才关闭。</li>
 *   <li>{@code return-timeout-days <= 0} 表示不自动关闭（只看不关），此时 {@link #scanCutoff} 返回 {@code null}。</li>
 * </ul>
 *
 * <p>时间相关的判定都显式接收 {@code now}，便于单测锁定边界；口径只在这里写一份，
 * 定时任务、手动端点、管理端预览文案都从本类取，避免第二套算法。
 */
@Component
public class ReturnTimeoutWindow {

    /** 自动关闭时写入 {@code oms_refund.operator} 的操作人标识，便于与人工操作区分。 */
    public static final String SYSTEM_OPERATOR = "system:timeout";

    private final int days;

    public ReturnTimeoutWindow(@Value("${yichen.mall.after-sale.return-timeout-days:7}") int days) {
        this.days = days;
    }

    public int getDays() {
        return days;
    }

    /** 是否启用自动关闭（{@code <= 0} 关闭该功能）。 */
    public boolean enabled() {
        return days > 0;
    }

    /** 到期日（含当天仍可操作）；未启用或缺锚点时返回 {@code null}。 */
    public LocalDate deadline(LocalDateTime anchor) {
        if (!enabled() || anchor == null) {
            return null;
        }
        return anchor.toLocalDate().plusDays(days);
    }

    /**
     * 滞期天数：{@code now} 的日期减去到期日。未到期为负数，到期日当天为 {@code 0}，
     * 次日起为 {@code 1}（即「可以关了」）。
     */
    public long overdueDays(LocalDateTime anchor, LocalDateTime now) {
        LocalDate deadline = deadline(anchor);
        if (deadline == null || now == null) {
            return 0L;
        }
        return ChronoUnit.DAYS.between(deadline, now.toLocalDate());
    }

    /** 是否已超期（到期日当天不算超期）。 */
    public boolean expired(LocalDateTime anchor, LocalDateTime now) {
        LocalDate deadline = deadline(anchor);
        return deadline != null && now != null && now.toLocalDate().isAfter(deadline);
    }

    /**
     * 扫描用的粗筛下界：{@code 今天 - N 天 的 00:00}。
     *
     * <p>锚点严格早于这个时刻的单，{@link #expired} 必定为 true；SQL 只按它过滤，
     * 精确判定仍在 Java 里复核一次，两处不会因为取整方式不同而漂移。
     */
    public LocalDateTime scanCutoff(LocalDateTime now) {
        if (!enabled() || now == null) {
            return null;
        }
        return now.toLocalDate().minusDays(days).atStartOfDay();
    }

    /** 关闭原因（逐字，写进 {@code close_reason} 留痕；日后改阈值不影响已关闭单的文案）。 */
    public String closeReason() {
        return "超过 " + days + " 天未寄回商品，系统自动关闭";
    }
}
