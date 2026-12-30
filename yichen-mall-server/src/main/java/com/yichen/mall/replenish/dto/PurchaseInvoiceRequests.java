package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 采购发票登记的请求体（M77）。
 *
 * <p>字段边界先在 DTO 拦一道（{@code code 400}），服务层只管业务规则：
 * 税率只收 0/6/9/13、开票日期不许未来、同供应商同号有效票不重复、逐张到货单不得超待开票额。
 */
public final class PurchaseInvoiceRequests {

    private PurchaseInvoiceRequests() {
    }

    /** 登记发票：一张发票只对一家供应商，{@code items} 逐张到货单填本次开票额。 */
    public record Create(
            @Schema(description = "供应商 ID（所有明细必须属于该供应商，且不能是「未指定供应商」）", example = "1")
            @NotNull(message = "请选择供应商") Long supplierId,
            @Schema(description = "供应商发票号（手填，同供应商内有效票不重复，作废后可重登同号）",
                    example = "FP20261228001")
            @NotBlank(message = "发票号不能为空")
            @Size(max = 32, message = "发票号最多 32 字") String invoiceNo,
            @Schema(description = "开票日期：不晚于今天，可回填过去（yyyy-MM-dd）", example = "2026-12-28")
            @NotNull(message = "请填写开票日期") LocalDate invoiceDate,
            @Schema(description = "税率百分数：只收 0 / 6 / 9 / 13", allowableValues = {"0", "6", "9", "13"},
                    example = "13")
            @NotNull(message = "请选择税率") BigDecimal taxRate,
            @Schema(description = "备注，最多 255 字") @Size(max = 255, message = "备注最多 255 字") String remark,
            @Schema(description = "开票明细：1~50 行，同一到货单只能出现一次，每行金额 > 0 且最多两位小数")
            @NotEmpty(message = "请至少选择一张到货单")
            @Size(max = 50, message = "一张发票最多开 50 张到货单")
            @Valid List<Item> items) {
    }

    /** 一行开票：哪张到货单、这次开多少（不含税）。 */
    public record Item(
            @Schema(description = "到货单 ID", example = "31")
            @NotNull(message = "请选择到货单") Long receiptId,
            @Schema(description = "本次开票金额（不含税，0.01 ~ 该单待开票额，最多两位小数）", example = "1200.00")
            @NotNull(message = "请填写本次开票金额")
            @DecimalMin(value = "0.01", message = "本次开票金额必须大于 0")
            @Digits(integer = 12, fraction = 2, message = "开票金额最多两位小数")
            BigDecimal amount) {
    }

    /** 作废发票。 */
    public record Void(
            @Schema(description = "作废原因，1~100 字", example = "发票号开错，供应商重开")
            @NotBlank(message = "请填写作废原因")
            @Size(max = 100, message = "作废原因最多 100 字") String reason) {
    }

    /**
     * 登记红字发票（M82）。
     *
     * <p>{@code items} 逐行指定蓝字明细的红冲额（<b>不按比例摊分</b>，见设计 §2.1）；
     * {@code amount} 只是头金额，服务端按 {@code items} 重算并校验相等。
     */
    public record Red(
            @Schema(description = "红冲不含税金额 = Σ items.amount（服务端按行重算，不等即拒）", example = "100.00")
            @NotNull(message = "请填写红冲金额")
            @DecimalMin(value = "0.01", message = "红冲金额必须大于 0")
            @Digits(integer = 12, fraction = 2, message = "红冲金额最多两位小数")
            BigDecimal amount,
            @Schema(description = "红字发票号（2~64 字，同供应商内不重复）", example = "HZ2026123000123")
            @NotBlank(message = "请填写红字发票号")
            @Size(min = 2, max = 64, message = "红字发票号 2~64 字") String redInvoiceNo,
            @Schema(description = "红冲日期：不晚于今天、不早于原票开票日（yyyy-MM-dd），缺省取今天",
                    example = "2026-12-30") LocalDate redDate,
            @Schema(description = "红冲原因，2~100 字", example = "金额开错，重开")
            @NotBlank(message = "请填写红冲原因")
            @Size(min = 2, max = 100, message = "红冲原因 2~100 字") String reason,
            @Schema(description = "备注，最多 255 字") @Size(max = 255, message = "备注最多 255 字") String remark,
            @Schema(description = "红冲明细：1~50 行，同一蓝字明细行只能出现一次，每行金额 > 0 且 ≤ 该行可红冲额")
            @NotEmpty(message = "请至少填写一行红冲明细")
            @Size(max = 50, message = "一张红字发票最多冲 50 行")
            List<@Valid RedItem> items) {
    }

    /** 红冲明细一行：{@code invoiceItemId} 是蓝字明细行 ID（额度锚点）。 */
    public record RedItem(
            @Schema(description = "蓝字发票明细行 ID（来自发票详情 items[].id）", example = "7")
            @NotNull(message = "请选择要冲的明细行") Long invoiceItemId,
            @Schema(description = "本行红冲额（不含税，0.01 ~ 该行可红冲额，最多两位小数）", example = "100.00")
            @NotNull(message = "请填写本行红冲额")
            @DecimalMin(value = "0.01", message = "本行红冲额必须大于 0")
            @Digits(integer = 12, fraction = 2, message = "本行红冲额最多两位小数")
            BigDecimal amount) {
    }
}
