package com.yichen.mall.replenish.mapper;

/** 渠道绑定的账户（M73）：回款归户时只需要 id 与名称快照。 */
public record AccountChannelRow(
        Long accountId,
        String accountName) {
}
