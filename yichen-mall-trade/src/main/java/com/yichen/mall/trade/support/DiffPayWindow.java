package com.yichen.mall.trade.support;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 补款时限：仅用于展示「剩余多久」，不自动关单（关单会牵动已回补的库存）。
 */
@Component
public class DiffPayWindow {

    private final int hours;

    public DiffPayWindow(@Value("${yichen.mall.after-sale.diff-pay-timeout-hours:72}") int hours) {
        this.hours = hours;
    }

    public int hours() {
        return hours;
    }

    /** 从商家收货（进 8）起算；<=0 或没有锚点时返回 null（不展示截止时间）。 */
    public LocalDateTime deadline(LocalDateTime receiveTime) {
        if (hours <= 0 || receiveTime == null) {
            return null;
        }
        return receiveTime.plusHours(hours);
    }
}
