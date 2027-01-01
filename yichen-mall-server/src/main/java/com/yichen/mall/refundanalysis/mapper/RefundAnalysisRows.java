package com.yichen.mall.refundanalysis.mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 售后退款归因的 mapper 行模型（M87）。
 *
 * <p>全部金额/计数一律用<b>包装类型</b>：只读聚合在空窗口时 {@code SUM(...)} / {@code SUM(CASE ...)}
 * 返回 {@code null}，映射到基本类型会抛 {@code ReflectionException} 让接口 500（M68 的教训）。
 * 基本类型字段只能来自 {@code COUNT(*)}（永不为 null）。
 */
public final class RefundAnalysisRows {

    private RefundAnalysisRows() {
    }

    /** 单头聚合（合并进 {@code Summary}）。 */
    public record SummaryRow(
            Long refundCount,
            Long refundQty,
            Long exchangeQty,
            BigDecimal refundAmount,
            Long unclassifiedCount) {
    }

    /** 明细级聚合：涉及 SKU 数与商品金额（{@code skuAmount} 口径，换货 0）。 */
    public record ItemAggRow(
            Long skuCount,
            BigDecimal skuAmount) {
    }

    /** 按原因分组（单头级）：一笔单一个原因码，所以金额/笔数只能在单头表聚合。 */
    public record ReasonRow(
            String code,
            String name,
            Integer sortNo,
            Long refundCount,
            Long qty,
            BigDecimal amount) {
    }

    /** 原因 → 涉及 SKU 数（明细级，与 {@link ReasonRow} 在 service 里合并）。 */
    public record ReasonSkuRow(
            String code,
            Long skuCount) {
    }

    /** SKU 排行行（明细级聚合）。 */
    public record SkuRow(
            Long skuId,
            String skuNo,
            String skuName,
            String spuName,
            Long supplierId,
            String supplierName,
            Long qty,
            BigDecimal amount,
            Long refundCount,
            LocalDateTime lastApplyTime) {
    }

    /** SKU × 原因件数（取最大者为「最常见原因」）。 */
    public record SkuReasonRow(
            Long skuId,
            String code,
            String name,
            Integer sortNo,
            Long qty) {
    }

    /** 导出行：原因 × SKU 组合。 */
    public record ExportRow(
            String code,
            String name,
            Long skuId,
            String skuNo,
            String skuName,
            String spuName,
            Long supplierId,
            String supplierName,
            Long qty,
            BigDecimal amount,
            Long refundCount) {
    }
}
