package com.yichen.mall.replenish.mapper;

/**
 * 供应商编码回填行（M60，CSV 导出用）。
 *
 * <p>位置映射：{@code id, code, name} 三列顺序必须与字段一致（见 {@link SupplierReconcileRow}）。
 * {@code code} 可空（历史供应商未编码时由 {@code SupplierNoService} 回写，理论上都填了）。
 */
public record SupplierCodeRow(
        Long id,
        String code,
        String name) {
}
