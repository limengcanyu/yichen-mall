package com.yichen.mall.replenish.mapper;

/**
 * 供应商简要信息（M71）：到货时快照账期、登记付款时快照名称。
 *
 * <p>列顺序必须与字段声明顺序逐列一致（record 位置映射）。
 */
public record SupplierBriefRow(
        Long id,
        String name,
        Integer paymentDays) {
}
