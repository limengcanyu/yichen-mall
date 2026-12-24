package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.Settlement;
import org.apache.ibatis.annotations.Mapper;

/**
 * 店铺结算单（M51）。只做基础 CRUD：区间聚合一律复用 {@code OrderMapper} / {@code RefundMapper}
 * 的既有区间方法，结算域不另写聚合 SQL（与看板同源才能保证两边数字相等）。
 */
@Mapper
public interface SettlementMapper extends BaseMapper<Settlement> {
}
