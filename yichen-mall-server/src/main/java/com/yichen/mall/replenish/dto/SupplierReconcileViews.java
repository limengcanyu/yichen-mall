package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 供应商对账（M60）的返回结构。
 *
 * <p>五个件数全部来自既有列，口径见 {@code SupplierReconcileQueryMapper}：
 * 到货 / 入库 / 拒收 / 已退 / 待退。**待退是查询时刻的实时余额**（{@code rejected − returned}），
 * 不是期末快照；跨月确认退货会让同一窗口的数字变化。
 *
 * <p>「未指定供应商」是**一等分组**：{@code supplierId} 为空、{@code supplierName} 固定为
 * {@link #UNSPECIFIED_NAME}，单独成行、排在最后、计入合计。
 */
public final class SupplierReconcileViews {

    /** 未指定供应商的展示名（唯一一份，管理端不要另写字面量）。 */
    public static final String UNSPECIFIED_NAME = "未指定供应商";

    private SupplierReconcileViews() {
    }

    /** 五个件数 + 三个计数（汇总行与合计行同一结构）。 */
    public record Quantities(
            @Schema(description = "到货件数（= 入库 + 拒收）", example = "120") Integer arrivedQty,
            @Schema(description = "入库件数（合格 + 让步）", example = "110") Integer receivedQty,
            @Schema(description = "拒收件数", example = "10") Integer rejectedQty,
            @Schema(description = "已退件数（退货单确认或待确认都算占用）", example = "6") Integer returnedQty,
            @Schema(description = "待退件数 = 拒收 − 已退（实时余额）", example = "4") Integer pendingReturnQty,
            @Schema(description = "到货批次数", example = "3") Integer receiptCount,
            @Schema(description = "涉及补货单数", example = "2") Integer orderCount,
            @Schema(description = "涉及 SKU 数", example = "5") Integer skuCount,
            @Schema(description = "入库金额（M61，= 入库件数 × 快照成本价；只累加有价行，全无有价行为 null）",
                    example = "9680.00") BigDecimal receivedAmount,
            @Schema(description = "拒收金额（M61，损失参考，不进应付）", example = "880.00") BigDecimal rejectedAmount,
            @Schema(description = "退货金额（M61，参考；拒收件从未入库，不冲减应付）", example = "176.00")
            BigDecimal returnedAmount,
            @Schema(description = "缺成本价的明细行数（M61，这些行不计入金额）", example = "0") Integer missingCostCount) {
    }

    /** 供应商汇总行。 */
    public record SupplierRow(
            @Schema(description = "供应商 ID，空表示补货单未指定供应商") Long supplierId,
            @Schema(description = "供应商名称快照；未指定时为「未指定供应商」") String supplierName,
            @Schema(description = "到货件数") Integer arrivedQty,
            @Schema(description = "入库件数") Integer receivedQty,
            @Schema(description = "拒收件数") Integer rejectedQty,
            @Schema(description = "已退件数") Integer returnedQty,
            @Schema(description = "待退件数（实时余额）") Integer pendingReturnQty,
            @Schema(description = "到货批次数") Integer receiptCount,
            @Schema(description = "涉及补货单数") Integer orderCount,
            @Schema(description = "涉及 SKU 数") Integer skuCount,
            @Schema(description = "入库金额（M61，只累加有价行）") BigDecimal receivedAmount,
            @Schema(description = "拒收金额（M61，损失参考）") BigDecimal rejectedAmount,
            @Schema(description = "退货金额（M61，参考）") BigDecimal returnedAmount,
            @Schema(description = "缺成本价的行数（M61）") Integer missingCostCount) {
    }

    /** 汇总响应：时间窗 + 全店合计 + 供应商行。 */
    public record Summary(
            @Schema(description = "统计起始日（含）", example = "2026-12-01") LocalDate from,
            @Schema(description = "统计结束日（含）", example = "2026-12-31") LocalDate to,
            @Schema(description = "全店合计（各供应商行累加）") Quantities totals,
            @Schema(description = "供应商行，按拒收件数倒序、未指定供应商排最后") List<SupplierRow> rows) {
    }

    /** 明细行：一条到货明细。 */
    public record DetailRow(
            @Schema(description = "到货明细行 ID", example = "31") Long itemId,
            @Schema(description = "到货单号", example = "RR20261225000002") String receiptNo,
            @Schema(description = "到货时间") LocalDateTime receiptCreatedAt,
            @Schema(description = "补货单号", example = "RP20261225000012") String replenishNo,
            @Schema(description = "供应商 ID，空表示未指定") Long supplierId,
            @Schema(description = "供应商名称快照") String supplierName,
            @Schema(description = "SKU ID", example = "1001") Long skuId,
            @Schema(description = "SKU 编码", example = "SP000100-1001") String skuNo,
            @Schema(description = "SKU 名称") String skuName,
            @Schema(description = "到货件数", example = "10") Integer arrivedQty,
            @Schema(description = "入库件数", example = "6") Integer receivedQty,
            @Schema(description = "拒收件数", example = "4") Integer rejectedQty,
            @Schema(description = "已退件数", example = "2") Integer returnedQty,
            @Schema(description = "待退件数（实时余额）", example = "2") Integer pendingReturnQty,
            @Schema(description = "快照成本价（M61，空 = 该行补货单生成时未维护）", example = "88.50")
            BigDecimal unitPrice,
            @Schema(description = "入库金额 =（合格 + 让步）× 成本价；缺价时为 null", example = "531.00")
            BigDecimal receivedAmount,
            @Schema(description = "拒收金额 = 拒收 × 成本价；缺价时为 null", example = "354.00")
            BigDecimal rejectedAmount,
            @Schema(description = "退货金额 = 已退 × 成本价；缺价时为 null", example = "177.00")
            BigDecimal returnedAmount) {
    }

    /** 未指定供应商的展示名（编辑器/前端同口径）。 */
    public static String nameOf(Long supplierId, String supplierName) {
        if (supplierId == null) {
            return UNSPECIFIED_NAME;
        }
        return supplierName == null || supplierName.isBlank() ? ("供应商 " + supplierId) : supplierName;
    }
}
