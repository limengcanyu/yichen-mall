package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.PurchaseInvoiceRedItem;
import org.apache.ibatis.annotations.Mapper;

/**
 * 采购红字发票明细 Mapper（M82）。
 *
 * <p>只走基础 CRUD（逐行 {@code insert}，行数 ≤50），{@code tenant_id} 由租户插件自动填充——
 * 不写自定义批量 INSERT，否则要手工写 {@code tenant_id} 列，与插件的补列逻辑打架。
 */
@Mapper
public interface PurchaseInvoiceRedItemMapper extends BaseMapper<PurchaseInvoiceRedItem> {
}
