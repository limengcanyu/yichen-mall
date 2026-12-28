package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 账户 KPI 合计（M72）：账户数 / 启用数 / 余额合计 / 账户已付合计 / 全店已付累计。
 *
 * <p>{@code paidTotal} 只算挂到账户上的有效付款，{@code shopPaidTotal} 是全店所有有效付款——
 * 两者之差就是「未指定账户」的部分，页面拿它提示还有多少付款没归户。列顺序与 {@code selectTotals} 一致。
 */
public record PaymentAccountTotalsRow(
        Long accountCount,
        Long enabledCount,
        BigDecimal balanceTotal,
        BigDecimal paidTotal,
        BigDecimal shopPaidTotal) {
}
