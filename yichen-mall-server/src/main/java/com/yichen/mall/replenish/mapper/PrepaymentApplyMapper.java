package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.PrepaymentApply;
import org.apache.ibatis.annotations.Mapper;

/**
 * 预付冲抵明细（M84）：只走 MyBatis-Plus 的插入与逻辑删除，
 * 查询在 {@link PrepaymentQueryMapper#selectApplies}（要 join 付款单状态，不用 wrapper）。
 */
@Mapper
public interface PrepaymentApplyMapper extends BaseMapper<PrepaymentApply> {
}
