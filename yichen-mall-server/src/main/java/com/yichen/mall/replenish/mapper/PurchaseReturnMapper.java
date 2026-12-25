package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.PurchaseReturn;
import org.apache.ibatis.annotations.Mapper;

/**
 * 采购退货单（M59）。状态流转用条件 UPDATE（{@code status = 0} 才生效），
 * 不整行覆盖，避免并发下重复确认/重复释放额度。
 */
@Mapper
public interface PurchaseReturnMapper extends BaseMapper<PurchaseReturn> {
}
