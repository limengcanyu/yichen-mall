package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 应付详情的到货明细行（M71）：一行 = 一张到货单的一条入库明细。
 *
 * <p>列顺序必须与字段声明顺序逐列一致（record 位置映射）。
 * {@code unitPrice} 为空表示这一行没维护成本价，此时 {@code lineAmount} 为空（缺价不当作 0）。
 */
public record PayableLineRow(
        Long itemId,
        Long skuId,
        String skuNo,
        String skuName,
        Integer arrivedQty,
        Integer receivedQty,
        Integer rejectedQty,
        BigDecimal unitPrice,
        BigDecimal lineAmount) {
}
