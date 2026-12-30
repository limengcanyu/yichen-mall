package com.yichen.mall.trade.mapper;

import java.math.BigDecimal;

/**
 * 单张票的已红冲累计（M81）。
 *
 * <p>字段顺序即 SQL 列顺序（MyBatis 对 record 走位置映射），改 SQL 列顺序必须同步改这里
 * （M80 的 {@code PaymentItemRow} 就因为加字段没改 {@code @Select} 让撤销付款 500）。
 *
 * <p>{@code redTotal} 的 {@code SUM} 已由 SQL 用 {@code COALESCE(..., 0.00)} 兜底：
 * 空集返回 {@code NULL} 会映射失败。
 */
public record OrderInvoiceRedRow(Long invoiceId, BigDecimal redTotal, Integer redCount) {
}
