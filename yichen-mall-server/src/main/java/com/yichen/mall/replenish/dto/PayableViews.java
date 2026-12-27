package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 应付账期与付款计划（M71）的返回结构。
 *
 * <p>五条口径：
 * <ol>
 *   <li><b>一条应付 = 一张到货单</b>：分次到货各有各的账期起算日，不按补货单合并；</li>
 *   <li><b>金额与 M61 同源</b>：{@code Σ (合格 + 让步) × 下单成本价快照}，拒收件不计；</li>
 *   <li><b>缺价不当作 0</b>：一行缺价即整单 {@code payableAmount = null}，状态记 {@code 4 金额待补}；</li>
 *   <li><b>到期日 = 到货日 + 账期快照</b>，逾期 = {@code 今天 > 到期日 且未付 > 0}（当天到期不算逾期）；</li>
 *   <li><b>已付只认有效付款单</b>，撤销后金额自动回落、明细留痕。</li>
 * </ol>
 */
public final class PayableViews {

    /** 未付：一分没付。 */
    public static final int STATUS_UNPAID = 0;
    /** 部分已付：付了但没付完。 */
    public static final int STATUS_PARTIAL = 1;
    /** 已付清（含应付为 0 的全拒收单）。 */
    public static final int STATUS_PAID = 2;
    /** 金额待补：有入库行为缺成本价，算不出应付，禁止登记付款。 */
    public static final int STATUS_PENDING_COST = 4;

    private PayableViews() {
    }

    /** summary 全量返回：KPI + 账龄 5 桶 + 供应商排行。 */
    public record Summary(
            @Schema(description = "统计窗口天数：30 / 90 / 180", example = "90") int days,
            @Schema(description = "窗口显示名", example = "近 90 天") String label,
            @Schema(description = "窗口起（含，按到货时间）") LocalDate start,
            @Schema(description = "窗口止（含）") LocalDate end,
            @Schema(description = "KPI 合计") Totals totals,
            @Schema(description = "未付金额的账龄 5 桶（合计恒等于 totals.unpaidAmount）") Aging aging,
            @Schema(description = "供应商排行（未指定供应商恒定排最后）") List<SupplierLine> suppliers) {
    }

    /** 窗口 KPI。 */
    public record Totals(
            @Schema(description = "应付合计（缺价单不计入）", example = "12860.00") BigDecimal payableAmount,
            @Schema(description = "已付合计（只算有效付款单）", example = "8000.00") BigDecimal paidAmount,
            @Schema(description = "未付合计 = 应付 − 已付", example = "4860.00") BigDecimal unpaidAmount,
            @Schema(description = "逾期未付金额", example = "1200.00") BigDecimal overdueAmount,
            @Schema(description = "逾期到货单数", example = "2") int overdueCount,
            @Schema(description = "有逾期未付的供应商数", example = "1") int overdueSuppliers,
            @Schema(description = "金额待补的单数（有入库行缺成本价）", example = "1") int pendingCostCount,
            @Schema(description = "窗口内应付单数（到货单数，不含全拒收单）", example = "9") int receiptCount) {
    }

    /** 未付金额的账龄分桶（按「今天 − 到期日」划分）。 */
    public record Aging(
            @Schema(description = "未到期", example = "3200.00") BigDecimal notDue,
            @Schema(description = "逾期 0~30 天", example = "1200.00") BigDecimal d0to30,
            @Schema(description = "逾期 31~60 天", example = "460.00") BigDecimal d31to60,
            @Schema(description = "逾期 61~90 天", example = "0.00") BigDecimal d61to90,
            @Schema(description = "逾期 90 天以上", example = "0.00") BigDecimal d90plus) {
    }

    /** 供应商排行一行。 */
    public record SupplierLine(
            @Schema(description = "供应商 ID，null 表示补货单未指定供应商") Long supplierId,
            @Schema(description = "供应商编码（未指定时为空）", example = "SUP0001") String code,
            @Schema(description = "供应商名称（未指定时为「未指定供应商」）", example = "华东数码供应链") String name,
            @Schema(description = "应付合计", example = "5860.00") BigDecimal payableAmount,
            @Schema(description = "已付合计", example = "4000.00") BigDecimal paidAmount,
            @Schema(description = "未付合计", example = "1860.00") BigDecimal unpaidAmount,
            @Schema(description = "逾期未付金额", example = "1200.00") BigDecimal overdueAmount,
            @Schema(description = "逾期单数", example = "2") int overdueCount,
            @Schema(description = "最长逾期天数；无逾期为 null", example = "12") Integer maxOverdueDays,
            @Schema(description = "应付单数", example = "4") int receiptCount,
            @Schema(description = "金额待补的单数", example = "1") int pendingCostCount) {
    }

    /** 应付列表一行（到货单粒度）。 */
    public record Row(
            @Schema(description = "到货单 ID（应付主键）", example = "31") Long receiptId,
            @Schema(description = "到货单号", example = "RR20261227000001") String receiptNo,
            @Schema(description = "来源补货单号", example = "CG20261225000001") String replenishNo,
            @Schema(description = "供应商 ID，null 表示未指定") Long supplierId,
            @Schema(description = "供应商名称快照", example = "华东数码供应链") String supplierName,
            @Schema(description = "到货时间", example = "2026-12-20T10:12:00") LocalDateTime arrivedAt,
            @Schema(description = "账期天数（到货时快照，0 = 现结）", example = "30") int paymentDays,
            @Schema(description = "到期日 = 到货日 + 账期", example = "2027-01-19") LocalDate dueDate,
            @Schema(description = "应付金额；金额待补时为 null", example = "1180.00") BigDecimal payableAmount,
            @Schema(description = "已付金额", example = "600.00") BigDecimal paidAmount,
            @Schema(description = "未付金额 = 应付 − 已付；金额待补时为 null", example = "580.00") BigDecimal unpaidAmount,
            @Schema(description = "是否逾期（今天 > 到期日 且未付 > 0）", example = "false") boolean overdue,
            @Schema(description = "逾期天数；未逾期为 null", example = "12") Integer overdueDays,
            @Schema(description = "状态：0 未付 / 1 部分已付 / 2 已付清 / 4 金额待补",
                    allowableValues = {"0", "1", "2", "4"}, example = "1") int status,
            @Schema(description = "状态文案", example = "部分已付") String statusLabel,
            @Schema(description = "入库行里缺成本价的行数（> 0 时金额算不全）", example = "0") int missingCostRows) {
    }

    /** 应付详情：单据头 + 到货明细行 + 付款记录。 */
    public record Detail(
            @Schema(description = "应付行（同列表结构）") Row payable,
            @Schema(description = "到货明细行（按 id 升序）") List<Line> lines,
            @Schema(description = "冲过这张到货单的付款记录（含已撤销，按付款时间倒序）") List<PaymentRef> payments) {
    }

    /** 到货明细行。 */
    public record Line(
            @Schema(description = "到货明细行 ID") Long itemId,
            @Schema(description = "SKU ID") Long skuId,
            @Schema(description = "SKU 编码", example = "SP000100-0001") String skuNo,
            @Schema(description = "SKU 名称", example = "极光蓝牙耳机 白") String skuName,
            @Schema(description = "本次到货件数（含拒收）", example = "40") int arrivedQty,
            @Schema(description = "入库件数 = 合格 + 让步", example = "38") int receivedQty,
            @Schema(description = "拒收件数（不入库、不计应付）", example = "2") int rejectedQty,
            @Schema(description = "下单成本价快照；null 表示未维护成本价", example = "31.00") BigDecimal unitPrice,
            @Schema(description = "行金额 = 入库件数 × 成本价；缺价时为 null", example = "1178.00") BigDecimal lineAmount) {
    }

    /** 详情里的一条付款记录。 */
    public record PaymentRef(
            @Schema(description = "付款单 ID", example = "8") Long paymentId,
            @Schema(description = "付款单号", example = "PM20261227000001") String paymentNo,
            @Schema(description = "付款时间", example = "2026-12-26T15:00:00") LocalDateTime paidAt,
            @Schema(description = "本次冲这张到货单的金额", example = "600.00") BigDecimal amount,
            @Schema(description = "付款方式：1 银行转账 / 2 现金 / 3 其它", allowableValues = {"1", "2", "3"},
                    example = "1") int method,
            @Schema(description = "付款方式文案", example = "银行转账") String methodLabel,
            @Schema(description = "状态：0 有效 / 1 已撤销", allowableValues = {"0", "1"}, example = "0") int status,
            @Schema(description = "状态文案", example = "有效") String statusLabel,
            @Schema(description = "备注") String remark,
            @Schema(description = "撤销时间；未撤销为 null") LocalDateTime voidedAt,
            @Schema(description = "撤销原因；未撤销为 null") String voidReason,
            @Schema(description = "登记人", example = "admin") String createdBy) {
    }

    /** 应付状态文案。 */
    public static String statusLabelOf(int status) {
        return switch (status) {
            case STATUS_UNPAID -> "未付";
            case STATUS_PARTIAL -> "部分已付";
            case STATUS_PAID -> "已付清";
            case STATUS_PENDING_COST -> "金额待补";
            default -> "未知";
        };
    }

    /** 付款方式文案。 */
    public static String methodLabelOf(int method) {
        return switch (method) {
            case 1 -> "银行转账";
            case 2 -> "现金";
            case 3 -> "其它";
            default -> "未知";
        };
    }
}
