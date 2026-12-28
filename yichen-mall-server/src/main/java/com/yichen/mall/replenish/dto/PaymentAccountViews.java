package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 付款账户与资金流水（M72）的返回结构。
 *
 * <p>四条口径：
 * <ol>
 *   <li><b>余额现算不落列</b>：{@code balance = openingBalance − paidAmount}，撤销付款自动回加；</li>
 *   <li><b>未指定账户的付款不进任何账户</b>：它们只出现在全店付款记录里，「余额合计」不含；</li>
 *   <li><b>流水含已撤销行</b>：撤销只在状态列标注，否则账面差额查不出原因；</li>
 *   <li><b>账号只回末四位</b>：库里明文存，接口一律 {@code **** 1234}。</li>
 * </ol>
 */
public final class PaymentAccountViews {

    public static final int STATUS_ENABLED = 1;
    public static final int STATUS_DISABLED = 2;

    private PaymentAccountViews() {
    }

    /** 列表：分页 + 全店 KPI + 账户行。 */
    public record ListView(
            @Schema(description = "页码", example = "1") long pageNo,
            @Schema(description = "每页条数", example = "20") long pageSize,
            @Schema(description = "总条数", example = "3") long total,
            @Schema(description = "全店 KPI（不受关键词与状态筛选影响）") Totals totals,
            @Schema(description = "账户行") List<Row> rows) {
    }

    /** 全店 KPI。 */
    public record Totals(
            @Schema(description = "区间天数的取值：30 / 90 / 180（回落 30）", example = "30") int days,
            @Schema(description = "区间显示名", example = "近 30 天") String label,
            @Schema(description = "账户总数（含停用）", example = "3") long accountCount,
            @Schema(description = "启用账户数", example = "3") long enabledCount,
            @Schema(description = "余额合计 = Σ 各账户余额（含负数，不含未归户付款）", example = "56400.00")
            BigDecimal balanceTotal,
            @Schema(description = "已付合计 = Σ 各账户有效付款金额", example = "600.00") BigDecimal paidTotal,
            @Schema(description = "全店已付累计（含未指定账户的付款）；与 paidTotal 之差 = 未归户金额",
                    example = "900.00")
            BigDecimal shopPaidTotal,
            @Schema(description = "区间流出：窗口内全店有效付款合计（含未归户付款）", example = "600.00")
            BigDecimal windowPaid) {
    }

    /** 账户一行。 */
    public record Row(
            @Schema(description = "账户 ID", example = "1") Long id,
            @Schema(description = "账户编码：AC+4 位自增，建后不可改", example = "AC0001") String code,
            @Schema(description = "账户名称", example = "招商银行基本户") String name,
            @Schema(description = "类型：1 银行 / 2 现金 / 3 第三方", allowableValues = {"1", "2", "3"},
                    example = "1") int type,
            @Schema(description = "类型文案", example = "银行") String typeLabel,
            @Schema(description = "开户行（现金/第三方可为空）", example = "招商银行上海分行") String bankName,
            @Schema(description = "账号脱敏（只回末四位）", example = "**** 5678") String accountNoMasked,
            @Schema(description = "期初余额", example = "50000.00") BigDecimal openingBalance,
            @Schema(description = "期初日期（流水区间默认左界）", example = "2026-01-01") LocalDate openingDate,
            @Schema(description = "已付合计（只算有效付款单）", example = "300.00") BigDecimal paidAmount,
            @Schema(description = "当前余额 = 期初 − 已付（可为负）", example = "49700.00") BigDecimal balance,
            @Schema(description = "有效付款笔数", example = "1") long paymentCount,
            @Schema(description = "状态：1 启用 / 2 停用", allowableValues = {"1", "2"}, example = "1") int status,
            @Schema(description = "状态文案", example = "启用") String statusLabel,
            @Schema(description = "排序", example = "10") Integer sortNo,
            @Schema(description = "备注") String remark) {
    }

    /** 详情：账户行 + 最近流水（默认 10 笔）。 */
    public record Detail(
            @Schema(description = "账户行（含余额与已付）") Row account,
            @Schema(description = "最近流水（付款时间倒序，含已撤销）") List<Flow> recentFlows) {
    }

    /** 账户流水一页。 */
    public record FlowList(
            @Schema(description = "账户 ID", example = "1") long accountId,
            @Schema(description = "区间起（含）", example = "2026-01-01") LocalDate from,
            @Schema(description = "区间止（含）", example = "2026-12-28") LocalDate to,
            @Schema(description = "当前余额（不受区间影响）", example = "49700.00") BigDecimal balance,
            @Schema(description = "已付合计（不受区间影响）", example = "300.00") BigDecimal paidTotal,
            @Schema(description = "页码", example = "1") long pageNo,
            @Schema(description = "每页条数", example = "20") long pageSize,
            @Schema(description = "总条数（区间内，含已撤销）", example = "1") long total,
            @Schema(description = "流水行") List<Flow> rows) {
    }

    /** 流水一行：一张付款单。 */
    public record Flow(
            @Schema(description = "付款单 ID", example = "8") Long paymentId,
            @Schema(description = "付款单号", example = "PM20261227000003") String paymentNo,
            @Schema(description = "付款时间", example = "2026-12-27T10:00:00") LocalDateTime paidAt,
            @Schema(description = "付款金额", example = "300.00") BigDecimal amount,
            @Schema(description = "供应商 ID", example = "1") Long supplierId,
            @Schema(description = "供应商名称快照", example = "华东数码供应链") String supplierName,
            @Schema(description = "付款方式：1 银行转账 / 2 现金 / 3 其它", allowableValues = {"1", "2", "3"},
                    example = "1") int method,
            @Schema(description = "付款方式文案", example = "银行转账") String methodLabel,
            @Schema(description = "状态：0 有效 / 1 已撤销", allowableValues = {"0", "1"}, example = "0") int status,
            @Schema(description = "状态文案", example = "有效") String statusLabel,
            @Schema(description = "撤销时间；未撤销为 null") LocalDateTime voidedAt,
            @Schema(description = "撤销原因；未撤销为 null") String voidReason,
            @Schema(description = "备注") String remark,
            @Schema(description = "冲销的到货单数", example = "1") int itemCount) {
    }

    public static String typeLabelOf(int type) {
        return switch (type) {
            case 1 -> "银行";
            case 2 -> "现金";
            case 3 -> "第三方";
            default -> "未知";
        };
    }

    public static String statusLabelOf(int status) {
        return status == STATUS_DISABLED ? "停用" : "启用";
    }

    public static String flowStatusLabelOf(int status) {
        return status == 1 ? "已撤销" : "有效";
    }

    /** 账号脱敏：只回末四位，空值返回 {@code null}（页面显示 —）。 */
    public static String maskAccountNo(String accountNo) {
        if (accountNo == null || accountNo.isBlank()) {
            return null;
        }
        String text = accountNo.trim();
        if (text.length() <= 4) {
            return "****";
        }
        return "**** " + text.substring(text.length() - 4);
    }

    /** 区间显示名：与 M69/M70/M71 的 30/90/180 同一套文案。 */
    public static String daysLabel(int days) {
        return switch (days) {
            case 90 -> "近 90 天";
            case 180 -> "近 180 天";
            default -> "近 30 天";
        };
    }
}
