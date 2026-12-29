package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 转账区间合计（M74）：区间转出 / 区间转入 / 有效笔数 / 已撤销笔数。
 *
 * <p><b>有效区间恒等式</b>：{@code turnedOut} 与 {@code turnedIn} 是同一批有效单的两侧，
 * 因此两者<b>必然相等</b>——区间里只要两边都算，搬运不改变全店金额，e2e 直接断言这一点。
 *
 * <p>映射到聚合的字段全用包装类型 + SQL 侧 {@code COALESCE} 双保险
 * （空集时 {@code SUM} 给 {@code NULL}，往基本类型塞 null 会抛 {@code ReflectionException}，v0.69.1 的坑）。
 */
public record CashTransferTotalsRow(
        BigDecimal turnedOut,
        BigDecimal turnedIn,
        Long transferCount,
        Long voidedCount) {
}
