package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 已结账区间（M75）：日记账与锁定判定共用。
 *
 * <p>{@code closingBalance} 是该区间末日的快照期末——<b>日记账只拿它做一次差异对账</b>，
 * 逐日行仍按当前状态重算（快照没有逐日粒度，设计 §4.4）。
 */
public record ClosedPeriodRow(
        String closeNo,
        LocalDate periodFrom,
        LocalDate periodTo,
        BigDecimal closingBalance) {
}
