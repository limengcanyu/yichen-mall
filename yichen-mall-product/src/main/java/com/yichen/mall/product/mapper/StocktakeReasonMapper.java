package com.yichen.mall.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.product.entity.StocktakeReason;

/**
 * 盘点差异原因字典 Mapper（M64）。
 *
 * <p>只用 MyBatis-Plus 的通用 CRUD：字典是低基数小表（≤ 几十行），每次现查、不加缓存
 * （加缓存会让「刚建的字典项不出现在归因下拉里」成为新坑）。
 */
public interface StocktakeReasonMapper extends BaseMapper<StocktakeReason> {
}
