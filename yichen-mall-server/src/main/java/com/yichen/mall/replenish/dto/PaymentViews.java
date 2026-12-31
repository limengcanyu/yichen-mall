package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 付款记录的返回结构（M71）。
 *
 * <p>撤销不改明细：已撤销的付款单仍在列表里（{@code status = 1} + 撤销原因），
 * 金额统计全部按 {@code status = 0} 过滤。
 */
public final class PaymentViews {

    public static final int ACTIVE = 0;
    public static final int VOIDED = 1;

    private PaymentViews() {
    }

    /** 付款单一行。 */
    public record View(
            @Schema(description = "付款单 ID", example = "8") Long id,
            @Schema(description = "付款单号：PM+yyyyMMdd+6 位当日序号", example = "PM20261227000001") String paymentNo,
            @Schema(description = "供应商 ID", example = "1") Long supplierId,
            @Schema(description = "供应商名称快照", example = "华东数码供应链") String supplierName,
            @Schema(description = "付款时间", example = "2026-12-26T15:00:00") LocalDateTime paidAt,
            @Schema(description = "付款总额 = Σ 冲销明细", example = "1800.00") BigDecimal amount,
            @Schema(description = "付款方式：1 银行转账 / 2 现金 / 3 其它", allowableValues = {"1", "2", "3"},
                    example = "1") int method,
            @Schema(description = "付款方式文案", example = "银行转账") String methodLabel,
            @Schema(description = "付款账户 ID（M72）；未指定为 null", example = "1") Long accountId,
            @Schema(description = "账户名称快照（M72）；未指定为 null", example = "招商银行基本户") String accountName,
            @Schema(description = "使用的预付单 ID（M84）；未用预付为 null", example = "5") Long prepaymentId,
            @Schema(description = "本次用预付冲抵的金额（M84）", example = "600.00") BigDecimal prepaidAmount,
            @Schema(description = "现金支出 = 付款总额 − 预付冲抵额（M84）", example = "1200.00")
            BigDecimal cashAmount,
            @Schema(description = "状态：0 有效 / 1 已撤销", allowableValues = {"0", "1"}, example = "0") int status,
            @Schema(description = "状态文案", example = "有效") String statusLabel,
            @Schema(description = "备注") String remark,
            @Schema(description = "冲销的到货单数（明细行数）", example = "2") int itemCount,
            @Schema(description = "冲销明细（按登记顺序；付款记录抽屉展开用）") java.util.List<Line> items,
            @Schema(description = "撤销时间；未撤销为 null") LocalDateTime voidedAt,
            @Schema(description = "撤销原因；未撤销为 null") String voidReason,
            @Schema(description = "登记人", example = "admin") String createdBy) {
    }

    /** 冲销明细一行：这笔付款冲了哪张到货单、冲了多少。 */
    public record Line(
            @Schema(description = "明细行 ID", example = "15") Long id,
            @Schema(description = "到货单 ID（应付主键）", example = "31") Long receiptId,
            @Schema(description = "到货单号", example = "RR20261227000001") String receiptNo,
            @Schema(description = "冲销的采购发票 ID（M80）；历史无票付款为 null", example = "3") Long invoiceId,
            @Schema(description = "供应商发票号（M80）；历史无票付款为 null", example = "FP20261228001") String invoiceNo,
            @Schema(description = "本行冲销金额", example = "600.00") BigDecimal amount) {
    }

    /** 登记付款的结果。 */
    public record CreateResult(
            @Schema(description = "付款单 ID", example = "8") Long paymentId,
            @Schema(description = "付款单号", example = "PM20261227000001") String paymentNo,
            @Schema(description = "供应商 ID", example = "1") Long supplierId,
            @Schema(description = "供应商名称快照", example = "华东数码供应链") String supplierName,
            @Schema(description = "付款总额", example = "1800.00") BigDecimal amount,
            @Schema(description = "冲销的到货单数", example = "2") int itemCount,
            @Schema(description = "用预付冲抵的金额（M84，未用为 0）", example = "600.00") BigDecimal prepaidAmount,
            @Schema(description = "现金支出 = 付款总额 − 预付冲抵额（M84）", example = "1200.00")
            BigDecimal cashAmount) {
    }

    /** 状态文案。 */
    public static String statusLabelOf(int status) {
        return status == VOIDED ? "已撤销" : "有效";
    }
}
