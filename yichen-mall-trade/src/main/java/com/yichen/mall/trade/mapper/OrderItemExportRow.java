package com.yichen.mall.trade.mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 订单明细导出的行投影（M53）。
 *
 * <p>{@code spuName} 取主数据当前名、{@code skuName} 是下单时快照——两者口径不同且都有用：
 * 前者用于按商品维度汇总，后者是订单凭据（改名不能回刷历史单）。
 *
 * <p>{@code refundedQuantity} 只算已完成（{@code status = 1}）的售后单；进行中与被拒绝的不计入已退。
 *
 * @param orderNo              订单号
 * @param status               订单状态数字
 * @param userId               下单用户（游客为负数，属既有映射）
 * @param createdAt            下单时间
 * @param payTime              支付时间，未支付为空
 * @param skuNo                SKU 业务编码（`pms_sku.sku_no`），老数据可能为空
 * @param spuId                商品 ID（明细快照）
 * @param spuName              商品名（主数据当前名）
 * @param skuId                SKU ID（明细快照）
 * @param skuName              SKU 名称（下单时快照，含规格）
 * @param quantity             购买件数
 * @param skuPrice             成交单价（含限时折扣后的价）
 * @param originPrice          原始价（未命中折扣时等于成交单价）
 * @param flashSaleName        命中的限时折扣活动名，未命中为空
 * @param lineAmount           行小计 = 成交单价 × 件数
 * @param refundedQuantity     已退件数（仅已完成售后）
 * @param orderPayAmount       订单实付（每行重复）
 * @param orderRefundedAmount  订单累计已退（每行重复）
 */
public record OrderItemExportRow(
        String orderNo,
        Integer status,
        Long userId,
        LocalDateTime createdAt,
        LocalDateTime payTime,
        String skuNo,
        Long spuId,
        String spuName,
        Long skuId,
        String skuName,
        Integer quantity,
        BigDecimal skuPrice,
        BigDecimal originPrice,
        String flashSaleName,
        BigDecimal lineAmount,
        Integer refundedQuantity,
        BigDecimal orderPayAmount,
        BigDecimal orderRefundedAmount) {
}
