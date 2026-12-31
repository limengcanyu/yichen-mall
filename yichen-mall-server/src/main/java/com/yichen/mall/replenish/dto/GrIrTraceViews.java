package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * GR/IR 差额溯源（M83）的视图。
 *
 * <p>五个金额的关系（逐单成立，故合计也成立）：
 * {@code payable = covered + open}、{@code invoiced = covered + over}。
 * 其中 {@code invoiced} 是<b>不截断</b>的净开票额（票面 − 已红冲，M82 口径），
 * {@code covered} 才是 M79 汇总里那个「已被票覆盖」的数（逐单取 min）。
 */
public final class GrIrTraceViews {

    /** 未开票。 */
    public static final int STATUS_UNINVOICED = 0;
    /** 部分开票。 */
    public static final int STATUS_PARTIAL = 1;
    /** 已开满。 */
    public static final int STATUS_FULL = 2;
    /** 超开票（票开多了）。 */
    public static final int STATUS_OVER = 3;
    /** 金额待补（有到货行缺成本价，应付算不出来）。 */
    public static final int STATUS_PENDING_COST = 4;

    private GrIrTraceViews() {
    }

    /** 汇总：五金额 + 五计数 + 账龄四档 + 逐供应商小计（全部由行 Java 累加）。 */
    public record Summary(
            @Schema(description = "窗口开始日（含），为空表示不限", example = "2026-12-01") String from,
            @Schema(description = "窗口结束日（含），为空表示不限", example = "2026-12-31") String to,
            @Schema(description = "应付合计（缺价单不计入）", example = "12860.00") BigDecimal payableAmount,
            @Schema(description = "净开票合计（不截断，含超开部分）", example = "8600.00") BigDecimal invoicedAmount,
            @Schema(description = "已被票覆盖合计 = Σ min(应付, 净开票)（= M79 的已开票）",
                    example = "8100.00") BigDecimal coveredAmount,
            @Schema(description = "未开票余额合计 = max(应付 − 净开票, 0)", example = "4760.00") BigDecimal openAmount,
            @Schema(description = "超开票合计 = max(净开票 − 应付, 0)", example = "500.00") BigDecimal overAmount,
            @Schema(description = "窗口内到货单数（不含全拒收单、含缺价单）", example = "9") int receiptCount,
            @Schema(description = "未开票单数", example = "2") int openCount,
            @Schema(description = "部分开票单数", example = "3") int partialCount,
            @Schema(description = "已开满单数", example = "3") int fullCount,
            @Schema(description = "超开票单数", example = "1") int overCount,
            @Schema(description = "金额待补单数（缺成本价，金额不进任何合计）", example = "1") int pendingCostCount,
            @Schema(description = "未开票余额的账龄分桶（四档之和 = 未开票合计）") Aging aging,
            @Schema(description = "逐供应商小计（未指定供应商恒排最后）") List<SupplierLine> suppliers) {
    }

    /** 未开票余额按「今天 − 到货日」分档；只有未开票部分进桶。 */
    public record Aging(
            @Schema(description = "0~30 天", example = "2600.00") BigDecimal d0to30,
            @Schema(description = "31~60 天", example = "1200.00") BigDecimal d31to60,
            @Schema(description = "61~90 天", example = "960.00") BigDecimal d61to90,
            @Schema(description = "90 天以上", example = "0.00") BigDecimal d90plus,
            @Schema(description = "31 天以上合计（= M79 的 over30Amount）", example = "2160.00") BigDecimal over30) {
    }

    /** 供应商小计一行。 */
    public record SupplierLine(
            @Schema(description = "供应商 ID，null 表示补货单未指定供应商") Long supplierId,
            @Schema(description = "供应商名称（未指定时为「未指定供应商」）", example = "深圳优选电子") String name,
            @Schema(description = "应付合计", example = "5860.00") BigDecimal payableAmount,
            @Schema(description = "净开票合计", example = "4000.00") BigDecimal invoicedAmount,
            @Schema(description = "未开票合计", example = "1860.00") BigDecimal openAmount,
            @Schema(description = "超开票合计", example = "0.00") BigDecimal overAmount,
            @Schema(description = "到货单数", example = "4") int receiptCount,
            @Schema(description = "金额待补单数", example = "0") int pendingCostCount,
            @Schema(description = "超 30 天仍未开票金额", example = "1200.00") BigDecimal over30Amount) {
    }

    /** 逐到货单一行。 */
    public record Row(
            @Schema(description = "到货单 ID", example = "31") Long receiptId,
            @Schema(description = "到货单号", example = "RR202612310001") String receiptNo,
            @Schema(description = "到货时间", example = "2026-12-20T10:00:00") LocalDateTime arrivedAt,
            @Schema(description = "供应商 ID，null 表示未指定") Long supplierId,
            @Schema(description = "供应商名称", example = "深圳优选电子") String supplierName,
            @Schema(description = "应付（入库金额）；缺价单为 null", example = "1770.00") BigDecimal payableAmount,
            @Schema(description = "净开票额（票面 − 已红冲，不截断）；缺价单为 null", example = "885.00")
            BigDecimal invoicedAmount,
            @Schema(description = "已被票覆盖 = min(应付, 净开票)", example = "885.00") BigDecimal coveredAmount,
            @Schema(description = "未开票余额 = max(应付 − 净开票, 0)", example = "885.00") BigDecimal openAmount,
            @Schema(description = "超开票 = max(净开票 − 应付, 0)", example = "0.00") BigDecimal overAmount,
            @Schema(description = "有效票张数（作废票不计）", example = "1") int invoiceCount,
            @Schema(description = "已红冲合计（该单所有有效票的已冲金额）", example = "0.00") BigDecimal redAmount,
            @Schema(description = "账龄天数（今天 − 到货日，到货当天 0）", example = "11") int ageDays,
            @Schema(description = "状态：0 未开票 / 1 部分开票 / 2 已开满 / 3 超开票 / 4 金额待补", example = "1") int status,
            @Schema(description = "状态文案", example = "部分开票") String statusLabel) {
    }

    /** 明细列表。 */
    public record Rows(
            @Schema(description = "明细行（按到货时间升序）") List<Row> rows,
            @Schema(description = "命中筛选的总行数（未截 limit 前）", example = "9") int total,
            @Schema(description = "是否被 limit 截断", example = "false") boolean truncated) {
    }

    /** 金额统一 2 位（HALF_UP）；null 原样返回（缺价单的「算不出来」不能被渲染成 0）。 */
    static BigDecimal money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    /** 未开票余额；应付为空（缺价单）时返回 null。 */
    public static BigDecimal openOf(BigDecimal payable, BigDecimal invoiced) {
        if (payable == null) {
            return null;
        }
        BigDecimal diff = payable.subtract(invoiced == null ? BigDecimal.ZERO : invoiced);
        return money(diff.signum() < 0 ? BigDecimal.ZERO : diff);
    }

    /** 超开票；应付为空时返回 null。 */
    public static BigDecimal overOf(BigDecimal payable, BigDecimal invoiced) {
        if (payable == null) {
            return null;
        }
        BigDecimal diff = (invoiced == null ? BigDecimal.ZERO : invoiced).subtract(payable);
        return money(diff.signum() < 0 ? BigDecimal.ZERO : diff);
    }

    /** 已被票覆盖 = min(应付, 净开票)；应付为空时返回 null。 */
    public static BigDecimal coveredOf(BigDecimal payable, BigDecimal invoiced) {
        if (payable == null) {
            return null;
        }
        BigDecimal inv = invoiced == null ? BigDecimal.ZERO : invoiced;
        return money(inv.compareTo(payable) > 0 ? payable : inv);
    }

    /** 状态：缺价优先 → 0 元应付算已开满 → 未开票 → 部分 → 已开满 → 超开。 */
    public static int statusOf(BigDecimal payable, BigDecimal invoiced, int missingCostRows) {
        if (missingCostRows > 0 || payable == null) {
            return STATUS_PENDING_COST;
        }
        BigDecimal inv = invoiced == null ? BigDecimal.ZERO : invoiced;
        if (payable.signum() == 0) {
            return STATUS_FULL;
        }
        if (inv.signum() == 0) {
            return STATUS_UNINVOICED;
        }
        int cmp = inv.compareTo(payable);
        if (cmp < 0) {
            return STATUS_PARTIAL;
        }
        return cmp == 0 ? STATUS_FULL : STATUS_OVER;
    }

    /** 状态文案（前端 tag 与 CSV 共用一套）。 */
    public static String statusLabelOf(int status) {
        return switch (status) {
            case STATUS_UNINVOICED -> "未开票";
            case STATUS_PARTIAL -> "部分开票";
            case STATUS_FULL -> "已开满";
            case STATUS_OVER -> "超开票";
            default -> "金额待补";
        };
    }

    /** 账龄天数：今天 − 到货日；到货时间晚于今天（时钟回拨/造数）收敛为 0。 */
    public static int ageDaysOf(LocalDateTime arrivedAt, LocalDate today) {
        if (arrivedAt == null || today == null) {
            return 0;
        }
        long days = ChronoUnit.DAYS.between(arrivedAt.toLocalDate(), today);
        return days < 0 ? 0 : (int) days;
    }
}
