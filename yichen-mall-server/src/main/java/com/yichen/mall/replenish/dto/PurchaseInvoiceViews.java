package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 采购发票的返回结构（M77）。
 *
 * <p>发票是<b>另一个维度</b>：只回答「供应商开了多少票」，不参与应付金额算式、不改付款。
 * 作废只置状态（{@code 1 → 2}）、明细保留，待开票额随状态过滤自动回落，
 * 与 M71「撤销只置状态」同一范式。
 */
public final class PurchaseInvoiceViews {

    private PurchaseInvoiceViews() {
    }

    /** 发票台账一行（列表用；不带明细）。 */
    public record Row(
            @Schema(description = "发票 ID", example = "3") Long id,
            @Schema(description = "供应商发票号", example = "FP20261228001") String invoiceNo,
            @Schema(description = "供应商 ID", example = "1") Long supplierId,
            @Schema(description = "供应商名称快照", example = "华东数码供应链") String supplierName,
            @Schema(description = "开票日期", example = "2026-12-28") LocalDate invoiceDate,
            @Schema(description = "不含税金额 = Σ 明细开票金额", example = "1200.00") BigDecimal amount,
            @Schema(description = "税率百分数", example = "13") BigDecimal taxRate,
            @Schema(description = "税额 = 不含税金额 × 税率 / 100", example = "156.00") BigDecimal taxAmount,
            @Schema(description = "价税合计 = 不含税金额 + 税额", example = "1356.00") BigDecimal totalAmount,
            @Schema(description = "覆盖的到货单数", example = "2") int itemCount,
            @Schema(description = "状态：1 有效 / 2 已作废", allowableValues = {"1", "2"}, example = "1") int status,
            @Schema(description = "状态文案", example = "有效") String statusLabel,
            @Schema(description = "备注") String remark,
            @Schema(description = "登记人", example = "admin") String createdBy,
            @Schema(description = "登记时间", example = "2026-12-28T10:00:00") LocalDateTime createdAt) {
    }

    /** 发票详情：头 + 逐到货单明细（带各单的开票前待开与累计价差）。 */
    public record Detail(
            @Schema(description = "发票头") Row invoice,
            @Schema(description = "开票明细（按行序）") List<Line> items,
            @Schema(description = "作废时间；未作废为 null") LocalDateTime voidedAt,
            @Schema(description = "作废原因；未作废为 null") String voidReason,
            @Schema(description = "作废人；未作废为 null") String voidedBy) {
    }

    /**
     * 一行开票明细。
     *
     * <p>{@code openBefore} 是<b>这张发票之前</b>的可开票额（= 入库金额 − 其它有效发票已开），
     * 便于回看「当时还能开多少」；{@code diffAfter} 是累计开票与入库金额的差（超开为正、欠开为负）。
     */
    public record Line(
            @Schema(description = "明细行 ID", example = "7") Long id,
            @Schema(description = "到货单 ID", example = "31") Long receiptId,
            @Schema(description = "到货单号", example = "RR20261228000001") String receiptNo,
            @Schema(description = "本行开票金额（不含税）", example = "600.00") BigDecimal invoiceAmount,
            @Schema(description = "该到货单入库金额（缺价时为 null）", example = "1200.00") BigDecimal payableAmount,
            @Schema(description = "该到货单累计开票额（含本票）", example = "1200.00") BigDecimal invoicedAmount,
            @Schema(description = "开票前待开票额", example = "600.00") BigDecimal openBefore,
            @Schema(description = "累计价差 = 累计开票 − 入库金额（超开为正、欠开为负）", example = "0.00")
            BigDecimal diffAfter) {
    }

    /** 台账汇总（区间内有效发票）+ 全量待开票口径。 */
    public record Summary(
            @Schema(description = "区间内有效发票张数", example = "5") long invoiceCount,
            @Schema(description = "区间内不含税合计", example = "6000.00") BigDecimal amount,
            @Schema(description = "区间内税额合计", example = "780.00") BigDecimal taxAmount,
            @Schema(description = "区间内价税合计", example = "6780.00") BigDecimal totalAmount,
            @Schema(description = "区间内覆盖到的到货单数（去重）", example = "8") long receiptCount,
            @Schema(description = "当前可开票到货单张数（全量，不受区间限制）", example = "3") long openReceiptCount,
            @Schema(description = "当前待开票金额合计（全量）", example = "2400.00") BigDecimal openReceiptAmount,
            @Schema(description = "金额待补的到货单张数（缺成本价，暂不能开票）", example = "1") long pendingCostCount,
            @Schema(description = "有价差的到货单数（累计开票 ≠ 入库金额）", example = "1") long diffReceiptCount,
            @Schema(description = "价差合计（超开为正、欠开为负）", example = "-0.02") BigDecimal diffAmount) {
    }

    /** 可开票到货单清单。 */
    public record OpenReceipts(
            @Schema(description = "合计：张数 / 待开票额 / 金额待补张数") OpenReceiptTotals totals,
            @Schema(description = "到货单行（按到货时间升序，先到的先开）") List<OpenReceipt> records) {
    }

    /** 可开票合计。 */
    public record OpenReceiptTotals(
            @Schema(description = "可开票到货单张数", example = "3") long receiptCount,
            @Schema(description = "待开票金额合计", example = "2400.00") BigDecimal openAmount,
            @Schema(description = "金额待补张数（缺成本价）", example = "1") long pendingCostCount) {
    }

    /** 可开票到货单一行。 */
    public record OpenReceipt(
            @Schema(description = "到货单 ID", example = "31") Long receiptId,
            @Schema(description = "到货单号", example = "RR20261228000001") String receiptNo,
            @Schema(description = "到货时间", example = "2026-12-28T09:00:00") LocalDateTime arrivedAt,
            @Schema(description = "供应商 ID", example = "1") Long supplierId,
            @Schema(description = "供应商名称", example = "华东数码供应链") String supplierName,
            @Schema(description = "入库金额", example = "1200.00") BigDecimal payableAmount,
            @Schema(description = "已开票额", example = "600.00") BigDecimal invoicedAmount,
            @Schema(description = "待开票额 = 入库金额 − 已开票额", example = "600.00") BigDecimal openAmount) {
    }

    /** 登记发票的结果。 */
    public record CreateResult(
            @Schema(description = "发票 ID", example = "3") Long invoiceId,
            @Schema(description = "供应商发票号", example = "FP20261228001") String invoiceNo,
            @Schema(description = "不含税金额", example = "1200.00") BigDecimal amount,
            @Schema(description = "税额", example = "156.00") BigDecimal taxAmount,
            @Schema(description = "价税合计", example = "1356.00") BigDecimal totalAmount,
            @Schema(description = "覆盖的到货单数", example = "2") int itemCount) {
    }

    /** 状态文案。 */
    public static String statusLabelOf(int status) {
        return status == 2 ? "已作废" : "有效";
    }
}
