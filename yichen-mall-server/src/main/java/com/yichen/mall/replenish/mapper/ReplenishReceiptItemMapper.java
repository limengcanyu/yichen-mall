package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.ReplenishReceiptItem;
import org.apache.ibatis.annotations.Mapper;

/**
 * 补货到货明细（M56）。只新增、不修改。
 */
@Mapper
public interface ReplenishReceiptItemMapper extends BaseMapper<ReplenishReceiptItem> {
}
