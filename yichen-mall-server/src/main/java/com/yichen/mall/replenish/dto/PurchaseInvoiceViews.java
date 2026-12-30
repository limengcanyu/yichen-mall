package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 采购发票的返回结构（M77）。
 *
 * <p>发票是<b>另一个维度</b>：只回答「供应商开了多少票」，不参与应付金额算式。
 * 作废只置状态（{@code 1 → 2}）、明细保留，待开票额随状态过滤自动回落，
 * 与 M71「撤销只置状态」同一范式。
 *
 * <p>M80 起多了<b>已付维度</b>：付款可以按票冲销（{@code pms_payment_item.invoice_id}），
 * 票的「已付 / 未付 / 付款状态」全部现算，表里不存第二份真相。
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
            @Schema(description = "登记时间", example = "2026-12-28T10:00:00") LocalDateTime createdAt,
            @Schema(description = "已付金额（M80：有效付款单按票冲销的合计，可跨多张到货单）", example = "600.00")
            BigDecimal paidAmount,
            @Schema(description = "未付金额 = max(票额 − 已付, 0)；作废票不参与付款，恒等于票额", example = "600.00")
            BigDecimal unpaidAmount,
            @Schema(description = "付款状态：1 未付 / 2 部分付 / 3 已付清",
                    allowableValues = {"1", "2", "3"}, example = "2") int payStatus,
            @Schema(description = "付款状态文案", example = "部分付") String payStatusLabel,
            @Schema(description = "已红冲额（M82：Σ 明细 red_amount，不含税）", example = "100.00") BigDecimal redAmount,
            @Schema(description = "净票额 = 票面 − 已红冲", example = "1100.00") BigDecimal netAmount,
            @Schema(description = "红冲状态：1 未红冲 / 2 部分红冲 / 3 全额红冲",
                    allowableValues = {"1", "2", "3"}, example = "2") int redStatus,
            @Schema(description = "红冲状态文案", example = "部分红冲") String redStatusLabel,
            @Schema(description = "已付超过净票额的部分 = max(已付 − 净票额, 0)；红冲后才可能大于 0",
                    example = "0.00") BigDecimal overPaid) {
    }

    /** 发票详情：头 + 逐到货单明细（带各单的开票前待开与累计价差）。 */
    public record Detail(
            @Schema(description = "发票头") Row invoice,
            @Schema(description = "开票明细（按行序）") List<Line> items,
            @Schema(description = "作废时间；未作废为 null") LocalDateTime voidedAt,
            @Schema(description = "作废原因；未作废为 null") String voidReason,
            @Schema(description = "作废人；未作废为 null") String voidedBy,
            @Schema(description = "红冲记录（M82，红冲日期倒序）") List<Red> reds,
            @Schema(description = "整票可红冲额 = 票面 − 已红冲", example = "100.00") BigDecimal redCap) {
    }

    /**
     * 一条红冲记录（M82）。
     *
     * <p>{@code items} 是逐到货单行的红冲额——红冲按行登记，所以审计也能逐行看回来。
     */
    public record Red(
            @Schema(description = "红冲单号", example = "PH20261230000001") String redNo,
            @Schema(description = "被冲的蓝字发票号", example = "FP20261228001") String invoiceNo,
            @Schema(description = "红字发票号", example = "HZ2026123000123") String redInvoiceNo,
            @Schema(description = "红冲日期", example = "2026-12-30") LocalDate redDate,
            @Schema(description = "红冲不含税金额", example = "100.00") BigDecimal amount,
            @Schema(description = "红冲税额", example = "13.00") BigDecimal taxAmount,
            @Schema(description = "覆盖的到货单行数", example = "1") int itemCount,
            @Schema(description = "红冲原因", example = "金额开错，重开") String reason,
            @Schema(description = "备注") String remark,
            @Schema(description = "登记人", example = "admin") String createdBy,
            @Schema(description = "登记时间") LocalDateTime createdAt,
            @Schema(description = "逐到货单行的红冲明细") List<RedLine> items) {
    }

    /** 红冲明细一行（M82）：一行 = 一条蓝字明细的本次红冲额。 */
    public record RedLine(
            @Schema(description = "到货单号", example = "RR20261228000001") String receiptNo,
            @Schema(description = "本行红冲额", example = "100.00") BigDecimal amount) {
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
            BigDecimal diffAfter,
            @Schema(description = "本票在本到货单上的已付（M80，只算有效付款单）", example = "600.00")
            BigDecimal paidAmount,
            @Schema(description = "本行已红冲额（M82）", example = "100.00") BigDecimal redAmount,
            @Schema(description = "本行可红冲额 = 本行开票金额 − 已红冲", example = "500.00") BigDecimal redCap) {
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
            @Schema(description = "价差合计（超开为正、欠开为负）", example = "-0.02") BigDecimal diffAmount,
            @Schema(description = "区间内红冲张数（M82，只算被冲的蓝字票仍有效的红冲单）", example = "1") long redCount,
            @Schema(description = "区间内已红冲额合计（不含税）", example = "100.00") BigDecimal redAmount,
            @Schema(description = "区间净开票额 = 不含税合计 − 已红冲合计", example = "5900.00") BigDecimal netAmount) {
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

    /** 见票付款的选票清单（M80）：一行 = 一个还能付的票对。 */
    public record PaymentOptions(
            @Schema(description = "可付票对（按到货时间升序，同一单内按发票 id 升序）") List<PaymentOption> records) {
    }

    /**
     * 一个可付票对。
     *
     * <p>{@code payableNow} = min(票级剩余, 单级剩余)，两个剩余都由 Service 现算，
     * 前端只负责预填与 max，不再自己算一遍。
     */
    public record PaymentOption(
            @Schema(description = "到货单 ID", example = "31") Long receiptId,
            @Schema(description = "到货单号", example = "RR20261228000001") String receiptNo,
            @Schema(description = "到货时间", example = "2026-12-28T09:00:00") LocalDateTime arrivedAt,
            @Schema(description = "供应商 ID", example = "1") Long supplierId,
            @Schema(description = "供应商名称", example = "华东数码供应链") String supplierName,
            @Schema(description = "发票 ID", example = "3") Long invoiceId,
            @Schema(description = "供应商发票号", example = "FP20261228001") String invoiceNo,
            @Schema(description = "开票日期", example = "2026-12-28") LocalDate invoiceDate,
            @Schema(description = "本票在本到货单上的开票额（不含税）", example = "600.00") BigDecimal invoiceAmount,
            @Schema(description = "本票对已付", example = "200.00") BigDecimal paidAmount,
            @Schema(description = "票级剩余 = 开票额 − 本票对已付", example = "400.00") BigDecimal invoiceOpenAmount,
            @Schema(description = "本行可付 = min(票级剩余, 单级剩余)", example = "400.00") BigDecimal payableNow) {
    }

    /** 状态文案。 */
    public static String statusLabelOf(int status) {
        return status == 2 ? "已作废" : "有效";
    }

    /** 付款状态：1 未付 / 2 部分付 / 3 已付清（票额 0 也按未付处理，作废票不参与付款）。 */
    public static int payStatusOf(BigDecimal amount, BigDecimal paid) {
        BigDecimal billed = amount == null ? BigDecimal.ZERO : amount;
        BigDecimal settled = paid == null ? BigDecimal.ZERO : paid;
        if (settled.signum() <= 0) {
            return PAY_STATUS_UNPAID;
        }
        return settled.compareTo(billed) >= 0 ? PAY_STATUS_PAID : PAY_STATUS_PARTIAL;
    }

    /** 付款状态文案。 */
    public static String payStatusLabelOf(int payStatus) {
        return switch (payStatus) {
            case PAY_STATUS_PARTIAL -> "部分付";
            case PAY_STATUS_PAID -> "已付清";
            default -> "未付";
        };
    }

    /** 未付金额：作废票不参与付款，未付恒等于票额；有效票按「票额 − 已付」收敛到 0。 */
    public static BigDecimal unpaidOf(int status, BigDecimal amount, BigDecimal paid) {
        BigDecimal billed = amount == null ? BigDecimal.ZERO : amount;
        if (status == 2) {
            return billed;
        }
        BigDecimal rest = billed.subtract(paid == null ? BigDecimal.ZERO : paid);
        return rest.signum() < 0 ? BigDecimal.ZERO : rest;
    }

    public static final int PAY_STATUS_UNPAID = 1;
    public static final int PAY_STATUS_PARTIAL = 2;
    public static final int PAY_STATUS_PAID = 3;

    // ------------------------------------------------------------------ M82 红冲

    public static final int RED_NONE = 1;
    public static final int RED_PARTIAL = 2;
    public static final int RED_FULL = 3;

    /**
     * 净票额（M82 唯一算式）：{@code 票面 − 已红冲}，负数收敛为 0。
     *
     * <p>红冲额逐行落在 {@code pms_purchase_invoice_item.red_amount}，这里只做减法；
     * 不要在别处再算一次「净额」，包括 SQL（SQL 侧统一用 {@code invoice_amount - red_amount}）。
     */
    public static BigDecimal netAmountOf(BigDecimal amount, BigDecimal redAmount) {
        BigDecimal billed = amount == null ? BigDecimal.ZERO : amount;
        BigDecimal red = redAmount == null ? BigDecimal.ZERO : redAmount;
        BigDecimal net = billed.subtract(red);
        return net.signum() < 0 ? BigDecimal.ZERO : net;
    }

    /** 红冲状态：未冲 / 部分 / 全额（净额 0 为全额）。 */
    public static int redStatusOf(BigDecimal amount, BigDecimal redAmount) {
        BigDecimal red = redAmount == null ? BigDecimal.ZERO : redAmount;
        if (red.signum() <= 0) {
            return RED_NONE;
        }
        return netAmountOf(amount, red).signum() <= 0 ? RED_FULL : RED_PARTIAL;
    }

    /** 红冲状态文案。 */
    public static String redStatusLabelOf(int redStatus) {
        return switch (redStatus) {
            case RED_PARTIAL -> "部分红冲";
            case RED_FULL -> "全额红冲";
            default -> "未红冲";
        };
    }

    /** 已付超过净票额的部分 = {@code max(已付 − 净票额, 0)}；红冲后才可能大于 0（不回退付款）。 */
    public static BigDecimal overPaidOf(BigDecimal paid, BigDecimal netAmount) {
        BigDecimal settled = paid == null ? BigDecimal.ZERO : paid;
        BigDecimal net = netAmount == null ? BigDecimal.ZERO : netAmount;
        BigDecimal over = settled.subtract(net);
        return over.signum() < 0 ? BigDecimal.ZERO : over;
    }
}
