package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.RefundReason;
import org.apache.ibatis.annotations.Mapper;

/**
 * 售后原因字典 Mapper（M28）。字典体量很小（≤50 行），一律整表取回后在内存里按位过滤。
 */
@Mapper
public interface RefundReasonMapper extends BaseMapper<RefundReason> {
}
