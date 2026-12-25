package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.ReplenishReceipt;
import org.apache.ibatis.annotations.Mapper;

/**
 * 补货到货单（M56）。到货单只新增、不修改、不删除（过程留痕）。
 */
@Mapper
public interface ReplenishReceiptMapper extends BaseMapper<ReplenishReceipt> {
}
