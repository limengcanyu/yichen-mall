package com.yichen.mall.trade.mapper;

import java.math.BigDecimal;

/**
 * 订单开票区间汇总行（M78）。
 *
 * <p>字段顺序即 {@code @Select} 的列顺序（MyBatis 对 record 走位置映射），
 * 改 SQL 列顺序时必须同步改这里。三个计数聚合都带 {@code COALESCE(..., 0)}：
 * 空表时 {@code SUM(...)} 返回 {@code NULL}，映射到基本类型会抛 {@code ReflectionException}
 * 让接口 500（M68 踩过、M77 又踩过一次）。
 */
public record OrderInvoiceSummaryRow(long pendingCount, BigDecimal pendingAmount, long issuedCount,
                                     BigDecimal issuedAmount, long rejectedCount) {
}
