package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.math.RoundingMode;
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

    /** 发票状态（M79）：未开票。 */
    public static final int INVOICE_NONE = 0;
    /** 发票状态：部分开票。 */
    public static final int INVOICE_PARTIAL = 1;
    /** 发票状态：已开满（含应付为 0 的全拒收单）。 */
    public static final int INVOICE_FULL = 2;
    /** 发票状态：金额待补 —— 应付算不出来，票额无从比较，单列一态。 */
    public static final int INVOICE_PENDING_COST = 3;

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
            @Schema(description = "票维度（M79 见票付款）：窗口内应付被有效采购发票覆盖了多少、还压着多少没票") GrIr grIr,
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

    /** 票维度汇总（M79）：窗口内「应付 ↔ 有效采购发票」的差，回答「压了多少票没到、压了多久」。 */
    public record GrIr(
            @Schema(description = "窗口应付合计（缺价单不计入）", example = "12860.00") BigDecimal payableAmount,
            @Schema(description = "已被有效发票覆盖的金额（不含税，按到货单逐张取 min(应付, 已开票)）",
                    example = "8000.00") BigDecimal invoicedAmount,
            @Schema(description = "未开票金额 = max(应付 − 已开票, 0)", example = "4860.00") BigDecimal openAmount,
            @Schema(description = "未开满的到货单数（含金额待补）", example = "3") int openCount,
            @Schema(description = "到货超过 30 天仍未开满的金额", example = "1200.00") BigDecimal over30Amount,
            @Schema(description = "到货超过 30 天仍未开满的单数", example = "1") int over30Count) {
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
            @Schema(description = "入库行里缺成本价的行数（> 0 时金额算不全）", example = "0") int missingCostRows,
            @Schema(description = "已开票金额（不含税，只认有效票；金额待补时为 null）", example = "600.00")
            BigDecimal invoicedAmount,
            @Schema(description = "未开票金额 = max(应付 − 已开票, 0)；金额待补时为 null", example = "580.00")
            BigDecimal openInvoiceAmount,
            @Schema(description = "发票状态：0 未开票 / 1 部分开票 / 2 已开满 / 3 金额待补",
                    allowableValues = {"0", "1", "2", "3"}, example = "1") int invoiceStatus,
            @Schema(description = "发票状态文案", example = "部分开票") String invoiceStatusLabel,
            @Schema(description = "最近一张有效发票号；无票为 null", example = "FP20261226000001") String invoiceNo,
            @Schema(description = "未付清的有效票数（M80：按票对判，票额 > 该票对已付）", example = "1")
            int unpaidInvoiceCount) {
    }

    /** 单张到货单的票额、最近票号与未付清票数（M79/M80 内部装配用，不再单独下发）。 */
    public record Invoice(BigDecimal invoicedAmount, String invoiceNo, int unpaidInvoiceCount) {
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

    /**
     * 未开票金额 = max(应付 − 已开票, 0)（M79 唯一实现，行级小字与窗口 KPI 共用）。
     *
     * <p>应付、已开票任一为空（缺价单）时返回 {@code null}：缺价不是 0，页面显示「—」。
     */
    public static BigDecimal openInvoiceOf(BigDecimal payable, BigDecimal invoiced) {
        if (payable == null || invoiced == null) {
            return null;
        }
        BigDecimal open = payable.subtract(invoiced);
        return open.signum() < 0 ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP) : open;
    }

    /** 发票状态：金额待补 → 3；一分没开 → 0；没开满 → 1；开满（或应付为 0）→ 2。 */
    public static int invoiceStatusOf(BigDecimal payable, BigDecimal invoiced) {
        if (payable == null) {
            return INVOICE_PENDING_COST;
        }
        if (payable.signum() == 0) {
            return INVOICE_FULL;
        }
        BigDecimal value = invoiced == null ? BigDecimal.ZERO : invoiced;
        if (value.signum() <= 0) {
            return INVOICE_NONE;
        }
        return value.compareTo(payable) < 0 ? INVOICE_PARTIAL : INVOICE_FULL;
    }

    /** 发票状态文案。 */
    public static String invoiceStatusLabelOf(int status) {
        return switch (status) {
            case INVOICE_NONE -> "未开票";
            case INVOICE_PARTIAL -> "部分开票";
            case INVOICE_FULL -> "已开满";
            case INVOICE_PENDING_COST -> "金额待补";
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
