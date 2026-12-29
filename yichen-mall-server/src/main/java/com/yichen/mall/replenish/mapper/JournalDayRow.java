package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 资金日记账的「一天」（M73）：该日流入合计 / 流出合计。只含有发生额的日子，空日期由服务层补零行。 */
public record JournalDayRow(
        LocalDate day,
        BigDecimal inflow,
        BigDecimal outflow) {
}
