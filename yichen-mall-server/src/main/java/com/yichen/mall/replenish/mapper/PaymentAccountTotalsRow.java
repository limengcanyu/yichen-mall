package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/** 账户 KPI 合计（M72）：账户数 / 启用数 / 余额合计 / 已付合计。列顺序与 {@code selectTotals} 一致。 */
public record PaymentAccountTotalsRow(
        Long accountCount,
        Long enabledCount,
        BigDecimal balanceTotal,
        BigDecimal paidTotal) {
}
