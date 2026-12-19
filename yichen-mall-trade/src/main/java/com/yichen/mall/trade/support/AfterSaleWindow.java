package com.yichen.mall.trade.support;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.enums.OrderStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 售后期限策略：确认收货后 N 天内可申请售后。
 *
 * <p>口径（M13 设计文档 §3）：
 * <ul>
 *   <li>只有「已完成」订单受期限约束；已支付/已发货属于在途，没有签收时间，不设限。</li>
 *   <li>锚点是 {@code oms_order.finish_time}（确认收货时间），截止时间为锚点 + N 天，含截止当天。</li>
 *   <li>{@code window-days <= 0} 表示不限制；历史数据 finish_time 为空时放行，不惩罚用户。</li>
 * </ul>
 *
 * <p>时间相关的判定都显式接收 {@code now}，便于单测锁定边界；生产调用走
 * {@link #check(Order)}，内部取服务器当前时间。
 */
@Component
public class AfterSaleWindow {

    private final int windowDays;

    public AfterSaleWindow(@Value("${yichen.mall.after-sale.window-days:15}") int windowDays) {
        this.windowDays = windowDays;
    }

    public int getWindowDays() {
        return windowDays;
    }

    /**
     * 售后截止时间；无期限（未开启、非已完成、缺确认收货时间）时返回 {@code null}。
     */
    public LocalDateTime deadline(Order order) {
        if (windowDays <= 0 || order == null || order.getFinishTime() == null) {
            return null;
        }
        if (order.getStatus() == null || order.getStatus() != OrderStatus.COMPLETED.getCode()) {
            return null;
        }
        return order.getFinishTime().plusDays(windowDays);
    }

    /** 剩余天数（向上取整，到期当天为 0）；无期限时返回 {@code null}。 */
    public Long daysLeft(Order order, LocalDateTime now) {
        LocalDateTime deadline = deadline(order);
        if (deadline == null) {
            return null;
        }
        if (!now.isBefore(deadline)) {
            return 0L;
        }
        long seconds = Duration.between(now, deadline).getSeconds();
        return (seconds + 86_399L) / 86_400L;
    }

    /** 是否已超过截止时间；截止时刻本身仍算可申请。 */
    public boolean expired(Order order, LocalDateTime now) {
        LocalDateTime deadline = deadline(order);
        return deadline != null && now.isAfter(deadline);
    }

    /** 申请入口统一校验：超期直接拒绝，文案带上配置天数。 */
    public void check(Order order) {
        if (expired(order, LocalDateTime.now())) {
            throw new BizException("已超过售后期限（确认收货后 " + windowDays + " 天），如有疑问请联系客服");
        }
    }
}
