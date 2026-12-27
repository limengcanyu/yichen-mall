package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.Payment;
import org.apache.ibatis.annotations.Mapper;

/**
 * 付款单（M71）。只新增与「置撤销状态」，不删行——撤销后付款记录仍要留痕。
 */
@Mapper
public interface PaymentMapper extends BaseMapper<Payment> {
}
