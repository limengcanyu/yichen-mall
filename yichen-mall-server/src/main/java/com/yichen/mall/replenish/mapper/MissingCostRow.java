package com.yichen.mall.replenish.mapper;

/**
 * 补货单缺成本价的明细行数（M61）。
 *
 * <p><b>列顺序必须与字段声明顺序逐列一致</b>（位置映射，见 {@link ReplenishSkuRow}）。
 */
public record MissingCostRow(Long orderId, Integer rowCount) {
}
