package com.yichen.mall.replenish.mapper;

/**
 * 补货建议需要的 SKU 视图行（M55）。
 *
 * <p><b>列顺序必须与字段声明顺序逐列一致</b>：MyBatis 给 record 做的是位置自动映射，
 * 不认 {@code AS} 别名（M53 踩过：列错位会把 {@code spu_name} 塞进 {@code skuId}，
 * 运行时报 {@code Cannot determine value type}）。改 select 时先对齐这里。
 */
public record ReplenishSkuRow(
        Long skuId,
        Long spuId,
        String skuNo,
        String skuName,
        String spuName,
        Integer stock,
        Integer lockedStock,
        Integer status,
        /** 主供应商 ID（M57，可空） */
        Long supplierId,
        /** 采购成本价（M61，可空 = 未维护；生成补货单时快照进明细） */
        java.math.BigDecimal costPrice) {

    /** 可售 = stock − locked_stock，全仓唯一口径（与看板低库存、商品列表一致）。 */
    public int available() {
        int s = stock == null ? 0 : stock;
        int l = lockedStock == null ? 0 : lockedStock;
        return s - l;
    }
}
