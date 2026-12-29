package com.yichen.mall.replenish.mapper;

import java.time.LocalDate;

/**
 * 命中一条已结账区间（M75）：锁定判定的返回值。
 *
 * <p>只查 {@code status = 1}（已重开的不再锁定），按 {@code period_to DESC} 取最近一期，
 * 让文案给出「最近一次结账」而不是更早的某批。
 */
public record LockHitRow(
        String closeNo,
        LocalDate periodFrom,
        LocalDate periodTo) {
}
