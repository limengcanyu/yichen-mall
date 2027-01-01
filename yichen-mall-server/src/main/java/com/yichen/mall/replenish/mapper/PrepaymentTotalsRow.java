package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 全店有效预付的五个合计（M84 KPI，M85 加「已退回」）。
 *
 * <p>SQL 里每个 {@code SUM} 都自带 {@code COALESCE(..., 0)}：空集返回 {@code NULL}
 * 往基本类型塞会抛 {@code ReflectionException}（v0.69.1 的坑）。
 * 这里金额用 {@code BigDecimal} 也不会踩，但统一兜住更省心。
 */
public record PrepaymentTotalsRow(
        BigDecimal totalAmount,
        BigDecimal usedAmount,
        BigDecimal refundedAmount,
        BigDecimal balance,
        Long activeCount) {

    /** M85 之前（无退回列）的兼容构造：{@code refundedAmount = 0}。 */
    public PrepaymentTotalsRow(BigDecimal totalAmount, BigDecimal usedAmount, BigDecimal balance,
                               Long activeCount) {
        this(totalAmount, usedAmount, BigDecimal.ZERO, balance, activeCount);
    }
}
