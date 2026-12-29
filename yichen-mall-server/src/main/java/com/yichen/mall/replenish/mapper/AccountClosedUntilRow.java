package com.yichen.mall.replenish.mapper;

import java.time.LocalDate;

/** 账户已结账截止日（M75）：账户列表一次查出全店各账户的「结到哪天」，不给每行多查一次。 */
public record AccountClosedUntilRow(
        Long accountId,
        LocalDate closedUntil) {
}
