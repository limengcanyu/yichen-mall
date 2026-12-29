package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 区间分项小计（M75）：{@code source} 1 回款净额 / 2 付款 / 3 费用 / 4 转入 / 5 转出。
 *
 * <p>只给「结账快照」与「差异定位」用；日记账的逐日行仍来自
 * {@code PaymentAccountMapper.selectDailyFlows}，两者窗口口径必须一致（左闭右开）。
 */
public record RangeBreakdownRow(
        Integer source,
        BigDecimal amount) {
}
