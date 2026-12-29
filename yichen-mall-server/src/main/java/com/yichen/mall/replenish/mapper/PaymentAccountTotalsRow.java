package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 账户 KPI 合计（M72 起，M73 扩为四来源）。
 *
 * <p>{@code paidTotal} 只算挂到账户上的有效付款，{@code shopPaidTotal} 是全店所有有效付款——
 * 两者之差就是「未指定账户」的付款；{@code receivedTotal} 与 {@code shopReceivedTotal} 同理，
 * 差量是「未归户」的回款。<b>聚合列全用包装类型</b>：空集时 SUM 可能为 NULL，
 * 往基本类型塞 null 会抛 {@code ReflectionException}（v0.69.1 的坑）。
 */
public record PaymentAccountTotalsRow(
        Long accountCount,
        Long enabledCount,
        BigDecimal balanceTotal,
        BigDecimal paidTotal,
        BigDecimal shopPaidTotal,
        BigDecimal receivedTotal,
        BigDecimal expenseTotal,
        BigDecimal shopReceivedTotal) {
}
