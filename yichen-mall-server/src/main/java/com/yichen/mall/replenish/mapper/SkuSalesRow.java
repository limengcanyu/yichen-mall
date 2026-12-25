package com.yichen.mall.replenish.mapper;

/**
 * 窗口内某 SKU 的已付款件数（M55）。列顺序与 record 字段一致（位置映射，见 {@link ReplenishSkuRow}）。
 */
public record SkuSalesRow(Long skuId, Integer quantity) {
}
