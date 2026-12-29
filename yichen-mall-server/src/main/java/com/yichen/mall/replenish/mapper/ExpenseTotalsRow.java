package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 费用区间合计（M73）：有效合计 / 有效笔数 / 已撤销笔数。
 *
 * <p><b>映射到基本类型的聚合必须自带 {@code COALESCE}</b>——空集时 MySQL 返回 {@code NULL}，
 * MyBatis 往基本类型塞 null 会抛 {@code ReflectionException} 让接口 500（v0.69.1 踩过）。
 * 这里 count/amount 全用包装类型 + SQL 侧 COALESCE 双保险。列顺序与 {@code ExpenseMapper.selectTotals} 一致。
 */
public record ExpenseTotalsRow(
        BigDecimal expenseTotal,
        Long expenseCount,
        Long voidedCount) {
}
