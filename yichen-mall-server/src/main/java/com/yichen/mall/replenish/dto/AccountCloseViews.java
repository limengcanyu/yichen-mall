package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 资金结账的返回结构（M75）。
 *
 * <p>五条口径：
 * <ol>
 *   <li><b>快照永不回写</b>：{@code closingBalance} 是结账时刻的期末，之后发生跨期退款也不改它；
 *       实时重算的 {@code liveClosing} 与 {@code variance} 是另一列，差异如实展示；</li>
 *   <li><b>一个账户一行</b>：批次详情按账户展开，页面上「这一期的 12,345 是怎么来的」由五分项回答；</li>
 *   <li><b>账户已删不报错</b>：{@code accountCode} 可能为 null（历史单要能打开，同 M74）；</li>
 *   <li><b>重开留痕</b>：{@code status = 2} 的批次仍可打开，{@code reopenReason/reopenedBy/reopenedAt} 一并下发；</li>
 *   <li><b>KPI 差异只算最近一期</b>：全量差异没有业务含义（重开的期已经不算账了）。</li>
 * </ol>
 */
public final class AccountCloseViews {

    private AccountCloseViews() {
    }

    /** 列表：分页 + KPI + 批次行。 */
    public record ListView(
            @Schema(description = "页码", example = "1") long pageNo,
            @Schema(description = "每页条数", example = "20") long pageSize,
            @Schema(description = "总条数", example = "2") long total,
            @Schema(description = "KPI（不受筛选影响）") Totals totals,
            @Schema(description = "批次行（按 period_to 倒序）") List<Row> rows) {
    }

    /** KPI：已结账/已重开期数、覆盖截止日、最近一期及其差异。 */
    public record Totals(
            @Schema(description = "已结账批次数（status = 1）", example = "2") long closedCount,
            @Schema(description = "已重开批次数（status = 2）", example = "0") long reopenedCount,
            @Schema(description = "已结账覆盖的最远日期；从未结账为 null", example = "2026-12-29")
            LocalDate closedUntil,
            @Schema(description = "最近一期结账单号；从未结账为 null", example = "JS20261229000001")
            String latestCloseNo,
            @Schema(description = "最近一期覆盖的账户数", example = "3") long latestAccountCount,
            @Schema(description = "最近一期差异合计（快照期末 − 实时期末；跨期退款为正）", example = "0.00")
            BigDecimal latestVariance) {
    }

    /** 批次一行。 */
    public record Row(
            @Schema(description = "批次 ID", example = "1") Long id,
            @Schema(description = "结账单号 JS+yyyyMMdd+6 位", example = "JS20261229000001") String closeNo,
            @Schema(description = "区间起（含）", example = "2026-12-01") LocalDate periodFrom,
            @Schema(description = "区间止（含）", example = "2026-12-31") LocalDate periodTo,
            @Schema(description = "范围：1 指定账户 / 2 全部账户", allowableValues = {"1", "2"}, example = "2")
            int scope,
            @Schema(description = "范围文案", example = "全部账户") String scopeLabel,
            @Schema(description = "本批账户数", example = "3") long accountCount,
            @Schema(description = "状态：1 已结账 / 2 已重开", allowableValues = {"1", "2"}, example = "1")
            int status,
            @Schema(description = "状态文案", example = "已结账") String statusLabel,
            @Schema(description = "结账人", example = "admin") String createdBy,
            @Schema(description = "结账时间", example = "2026-12-29T18:00:00") LocalDateTime createdAt,
            @Schema(description = "反结账人；未重开为 null") String reopenedBy,
            @Schema(description = "反结账时间；未重开为 null") LocalDateTime reopenedAt,
            @Schema(description = "反结账原因；未重开为 null") String reopenReason,
            @Schema(description = "备注") String remark) {
    }

    /** 批次详情：批次 + 逐账户快照（含实时期末与差异）。 */
    public record Detail(
            @Schema(description = "批次行") Row close,
            @Schema(description = "逐账户快照行") List<Item> items) {
    }

    /** 快照一行：区间六数 + 八来源分项 + 实时期末与差异。 */
    public record Item(
            @Schema(description = "账户 ID", example = "1") Long accountId,
            @Schema(description = "账户编码（账户已删为 null）", example = "AC0001") String accountCode,
            @Schema(description = "账户名称快照（改名不回刷）", example = "招商银行基本户") String accountName,
            @Schema(description = "区间首日日初", example = "50000.00") BigDecimal openingBalance,
            @Schema(description = "区间内流入（回款净额 + 转入 + 预付退回）", example = "1200.00")
            BigDecimal inflow,
            @Schema(description = "区间内流出（付款 + 费用 + 转出 + 预付）", example = "3800.00")
            BigDecimal outflow,
            @Schema(description = "区间末日日末（快照，永不回写）", example = "47400.00")
            BigDecimal closingBalance,
            @Schema(description = "区间内有效付款", example = "300.00") BigDecimal paidAmount,
            @Schema(description = "区间内回款净额（成功支付 − 订单已退）", example = "1200.00")
            BigDecimal receivedAmount,
            @Schema(description = "区间内有效费用", example = "800.00") BigDecimal expenseAmount,
            @Schema(description = "区间内有效转入", example = "30000.00") BigDecimal transferIn,
            @Schema(description = "区间内有效转出", example = "27000.00") BigDecimal transferOut,
            @Schema(description = "区间内预付支出（M84）", example = "2000.00") BigDecimal prepaidAmount,
            @Schema(description = "区间内预付退回（M85，计入流入）", example = "700.00")
            BigDecimal prepaidRefundAmount,
            @Schema(description = "区间天数（含两端）", example = "31") int dayCount,
            @Schema(description = "实时重算的区间末日期末；账户已删为 null", example = "47400.00")
            BigDecimal liveClosing,
            @Schema(description = "差异 = 快照期末 − 实时期末（跨期退款为正）；账户已删为 null", example = "0.00")
            BigDecimal variance) {
    }

    public static String scopeLabelOf(int scope) {
        return scope == 1 ? "指定账户" : "全部账户";
    }

    public static String statusLabelOf(int status) {
        return status == 2 ? "已重开" : "已结账";
    }
}
