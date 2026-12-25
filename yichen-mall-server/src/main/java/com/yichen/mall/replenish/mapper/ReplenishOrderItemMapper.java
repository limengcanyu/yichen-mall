package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.ReplenishOrderItem;
import org.apache.ibatis.annotations.Mapper;

/**
 * 补货单明细（M55，快照语义）。生成后只读，不做更新。
 */
@Mapper
public interface ReplenishOrderItemMapper extends BaseMapper<ReplenishOrderItem> {
}
