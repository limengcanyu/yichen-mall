package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 可开票到货单的合计（M77）：张数、{@code Σ 待开票额}、金额待补张数。
 *
 * <p>三个字段都是基本类型 / 金额，SQL 里必须逐列 {@code COALESCE(..., 0)}
 * ——空集时 MySQL 返回 {@code NULL}，MyBatis 往基本类型塞 null 会抛 {@code ReflectionException}（M68 的坑）。
 */
public record OpenReceiptTotalsRow(long receiptCount, BigDecimal openAmount, long pendingCostCount) {
}
