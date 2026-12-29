package com.yichen.mall.replenish.dto;

import com.yichen.mall.replenish.entity.BankStatement;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 银行对账单与余额调节表的返回结构（M76）。
 *
 * <p>五条口径：
 * <ol>
 *   <li><b>对账单不进余额</b>：这里所有金额只描述「银行怎么说」与「账内怎么记」，</li>
 *   <li><b>两个期末各自为政</b>：{@code statementBalance} 来自 CSV 末行，{@code bookBalance}
 *       永远现算（{@code PaymentAccountService.rangeSummary}），批次不落账面数字；</li>
 *   <li><b>调节表恒等式</b>：{@code variance = (statementBalance − bankOnlyNet) − (bookBalance + bookOnlyNet)}，
 *       四个数在同一响应里必须自洽（差一分都是真差错）；</li>
 *   <li><b>已勾行数现算</b>：{@code matchedCount} 不落列，永远数出来的；</li>
 *   <li><b>文案只有一份</b>：状态 / 方向 / 来源 / 勾对方式的中文都在本类静态方法里。</li>
 * </ol>
 */
public final class BankStatementViews {

    public static final int STATUS_OPEN = BankStatement.STATUS_OPEN;
    public static final int STATUS_SETTLED = BankStatement.STATUS_SETTLED;

    private BankStatementViews() {
    }

    /** 列表：分页 + KPI + 批次行。 */
    public record ListView(
            @Schema(description = "页码", example = "1") long pageNo,
            @Schema(description = "每页条数", example = "20") long pageSize,
            @Schema(description = "总条数", example = "3") long total,
            @Schema(description = "KPI（不受账户与状态筛选影响）") Totals totals,
            @Schema(description = "批次行") List<Row> rows) {
    }

    /** KPI：差只算最近一期（已定稿的期也算账，定稿是「认了」不是「作废」）。 */
    public record Totals(
            @Schema(description = "批次数（含已定稿）", example = "5") long batchCount,
            @Schema(description = "未定稿批次数", example = "2") long openCount,
            @Schema(description = "待勾对行数合计（所有未定稿批次的未勾行）", example = "37") long pendingLines,
            @Schema(description = "最近一期批次号", example = "BD20261229000001") String latestBatchNo,
            @Schema(description = "最近一期差额（缺银行期末余额时为 null）", example = "0.00")
            BigDecimal latestVariance) {
    }

    /** 批次一行。 */
    public record Row(
            @Schema(description = "批次 ID", example = "1") Long id,
            @Schema(description = "批次号：BD+yyyyMMdd+6 位当日序号", example = "BD20261229000001") String batchNo,
            @Schema(description = "账户 ID", example = "1") Long accountId,
            @Schema(description = "账户编码快照", example = "AC0001") String accountCode,
            @Schema(description = "账户名称快照", example = "招商银行基本户") String accountName,
            @Schema(description = "区间起（含）", example = "2026-12-01") LocalDate periodFrom,
            @Schema(description = "区间止（含）", example = "2026-12-28") LocalDate periodTo,
            @Schema(description = "导入行数", example = "12") int lineCount,
            @Schema(description = "已勾行数（现算）", example = "10") long matchedCount,
            @Schema(description = "银行期末余额（可空）", example = "44500.00") BigDecimal statementBalance,
            @Schema(description = "状态：1 对账中 / 2 已定稿", allowableValues = {"1", "2"}, example = "1")
            int status,
            @Schema(description = "状态文案", example = "对账中") String statusLabel,
            @Schema(description = "导入人", example = "admin") String createdBy,
            @Schema(description = "导入时间", example = "2026-12-29T10:00:00") LocalDateTime createdAt,
            @Schema(description = "定稿时间", example = "2026-12-29T10:30:00") LocalDateTime settledAt,
            @Schema(description = "备注", example = "12 月对账单") String remark) {
    }

    /** 详情：批次头 + 调节表 + 逐行 + 账有银无段。 */
    public record Detail(
            @Schema(description = "批次头") Batch batch,
            @Schema(description = "余额调节表（四数 + 差额）") Reconcile reconcile,
            @Schema(description = "银行流水逐行（日期升序）") List<Line> lines,
            @Schema(description = "账有银无：区间内有效但未被本批勾对的账内流水") List<Flow> bookOnly) {
    }

    /** 批次头。 */
    public record Batch(
            @Schema(description = "批次 ID", example = "1") Long id,
            @Schema(description = "批次号", example = "BD20261229000001") String batchNo,
            @Schema(description = "账户 ID", example = "1") Long accountId,
            @Schema(description = "账户编码快照", example = "AC0001") String accountCode,
            @Schema(description = "账户名称快照", example = "招商银行基本户") String accountName,
            @Schema(description = "区间起（含）", example = "2026-12-01") LocalDate periodFrom,
            @Schema(description = "区间止（含）", example = "2026-12-28") LocalDate periodTo,
            @Schema(description = "导入行数", example = "12") int lineCount,
            @Schema(description = "已勾行数（现算）", example = "10") long matchedCount,
            @Schema(description = "银行期末余额（可空）", example = "44500.00") BigDecimal statementBalance,
            @Schema(description = "状态：1 对账中 / 2 已定稿", allowableValues = {"1", "2"}, example = "1")
            int status,
            @Schema(description = "状态文案", example = "对账中") String statusLabel,
            @Schema(description = "导入人", example = "admin") String createdBy,
            @Schema(description = "导入时间", example = "2026-12-29T10:00:00") LocalDateTime createdAt,
            @Schema(description = "定稿人", example = "admin") String settledBy,
            @Schema(description = "定稿时间", example = "2026-12-29T10:30:00") LocalDateTime settledAt,
            @Schema(description = "备注", example = "12 月对账单") String remark) {
    }

    /**
     * 余额调节表（{@code BankReconcile.of(...)} 是唯一算式）。
     *
     * <p>{@code bankOnlyNet} = 银有账无（银行有、账内没记）的净额，正数是银行多出的收入；
     * {@code bookOnlyNet} = 账有银无的净额，正数是账内已记但银行还没扣/到。
     * 两个净额都表示「只有一边记了」的影响，所以要<b>各自从本侧的期末里减掉</b>之后两边才可比。
     */
    public record Reconcile(
            @Schema(description = "银行期末余额（对账单末行，可空）", example = "44500.00")
            BigDecimal statementBalance,
            @Schema(description = "账面期末余额（区间末现算，含结账快照）", example = "44320.00")
            BigDecimal bookBalance,
            @Schema(description = "银有账无净额 = 未勾银行行 收入 − 支出", example = "0.00")
            BigDecimal bankOnlyNet,
            @Schema(description = "账有银无净额 = 未勾账内流水 流入 − 流出", example = "0.00")
            BigDecimal bookOnlyNet,
            @Schema(description = "调整后银行余额 = 银行期末 − 银有账无", example = "44500.00")
            BigDecimal adjustedBank,
            @Schema(description = "调整后账面余额 = 账面期末 − 账有银无", example = "44320.00")
            BigDecimal adjustedBook,
            @Schema(description = "差额 = 调整后银行 − 调整后账面；缺银行期末余额时为 null", example = "180.00")
            BigDecimal variance,
            @Schema(description = "是否已平（差额为 0 且银行期末余额非空）", example = "false")
            boolean balanced) {
    }

    /** 银行流水一行。 */
    public record Line(
            @Schema(description = "行 ID", example = "1") Long id,
            @Schema(description = "流水日期", example = "2026-12-05") LocalDate txnDate,
            @Schema(description = "方向：1 收入 / 2 支出", allowableValues = {"1", "2"}, example = "2")
            int direction,
            @Schema(description = "方向文案", example = "支出") String directionLabel,
            @Schema(description = "金额（恒为正）", example = "300.00") BigDecimal amount,
            @Schema(description = "银行给的当日余额，可空", example = "44200.00") BigDecimal balanceAfter,
            @Schema(description = "对方户名", example = "华东数码供应链") String counterparty,
            @Schema(description = "摘要", example = "货款") String summary,
            @Schema(description = "银行流水号", example = "BK20261205001") String bankTxnNo,
            @Schema(description = "勾到的账内来源 1 回款 / 2 采购付款 / 3 费用 / 4 转账", example = "2")
            Integer matchSource,
            @Schema(description = "勾到的来源文案", example = "采购付款") String matchSourceLabel,
            @Schema(description = "勾到的来源单据 ID", example = "8") Long matchRefId,
            @Schema(description = "勾到的来源单号", example = "PM20261227000003") String matchRefNo,
            @Schema(description = "勾到的流水日期", example = "2026-12-05") LocalDate matchFlowDate,
            @Schema(description = "勾对方式：1 自动 / 2 手工", allowableValues = {"1", "2"}, example = "2")
            Integer matchType,
            @Schema(description = "勾对方式文案", example = "手工") String matchTypeLabel,
            @Schema(description = "勾对时间", example = "2026-12-29T10:00:00") LocalDateTime matchedAt,
            @Schema(description = "勾对人", example = "admin") String matchedBy) {
    }

    /** 账内未勾流水（账有银无段 / 勾对候选）。 */
    public record Flow(
            @Schema(description = "来源：1 回款 / 2 采购付款 / 3 费用 / 4 转账", allowableValues = {"1", "2", "3", "4"},
                    example = "2") int source,
            @Schema(description = "来源文案", example = "采购付款") String sourceLabel,
            @Schema(description = "来源单据 ID", example = "8") Long refId,
            @Schema(description = "来源单号", example = "PM20261227000003") String refNo,
            @Schema(description = "发生日期", example = "2026-12-05") LocalDate occurredOn,
            @Schema(description = "方向：1 流入 / 2 流出", allowableValues = {"1", "2"}, example = "2")
            int direction,
            @Schema(description = "方向文案", example = "流出") String directionLabel,
            @Schema(description = "金额（绝对值）", example = "300.00") BigDecimal amount,
            @Schema(description = "关联方 / 摘要", example = "华东数码供应链") String partyName,
            @Schema(description = "备注", example = "货款") String remark) {
    }

    /** 导入预览：只校验不落库。 */
    public record Preview(
            @Schema(description = "账户 ID", example = "1") Long accountId,
            @Schema(description = "账户名称", example = "招商银行基本户") String accountName,
            @Schema(description = "账户是否启用（停用允许历史对账，给 warning）", example = "true")
            boolean accountEnabled,
            @Schema(description = "可导入行数", example = "12") int lineCount,
            @Schema(description = "区间起（含）", example = "2026-12-01") LocalDate periodFrom,
            @Schema(description = "区间止（含）", example = "2026-12-28") LocalDate periodTo,
            @Schema(description = "银行期末余额（末行非空余额）", example = "44500.00") BigDecimal statementBalance,
            @Schema(description = "前 10 行示例") List<PreviewLine> sample,
            @Schema(description = "校验错误（最多 20 条，有错不许导入）") List<String> errors,
            @Schema(description = "提示（不阻断导入，如账户已停用）") List<String> warnings,
            @Schema(description = "是否可导入（errors 为空）", example = "true") boolean valid) {
    }

    /** 预览行。 */
    public record PreviewLine(
            @Schema(description = "流水日期", example = "2026-12-05") LocalDate txnDate,
            @Schema(description = "方向：1 收入 / 2 支出", example = "2") int direction,
            @Schema(description = "方向文案", example = "支出") String directionLabel,
            @Schema(description = "金额", example = "300.00") BigDecimal amount,
            @Schema(description = "银行给的当日余额", example = "44200.00") BigDecimal balanceAfter,
            @Schema(description = "对方户名", example = "华东数码供应链") String counterparty,
            @Schema(description = "摘要", example = "货款") String summary,
            @Schema(description = "银行流水号", example = "BK20261205001") String bankTxnNo) {
    }

    /** 自动勾对结果：四数与「未勾行数」守恒（I4）。 */
    public record AutoMatchResult(
            @Schema(description = "自动勾上的行数", example = "8") int matched,
            @Schema(description = "有多个候选、留待手工的行数", example = "2") int ambiguous,
            @Schema(description = "没有候选的行数", example = "2") int noCandidate,
            @Schema(description = "勾完后仍未勾的行数", example = "4") int remain) {
    }

    /** 状态文案：唯一实现（列表、详情、导出共用）。 */
    public static String statusLabelOf(Integer status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case STATUS_OPEN -> "对账中";
            case STATUS_SETTLED -> "已定稿";
            default -> "未知";
        };
    }

    /** 方向文案：1 收入 / 2 支出（银行行口径）。 */
    public static String directionLabelOf(Integer direction) {
        if (direction == null) {
            return "";
        }
        return direction == 1 ? "收入" : "支出";
    }

    /** 来源文案：与 M72–M75 的流水来源同一套编码。 */
    public static String sourceLabelOf(Integer source) {
        if (source == null) {
            return "";
        }
        return switch (source) {
            case 1 -> "回款";
            case 2 -> "采购付款";
            case 3 -> "费用";
            case 4 -> "转账";
            default -> "未知";
        };
    }

    /** 勾对方式文案：1 自动 / 2 手工（未勾返回空串）。 */
    public static String matchTypeLabelOf(Integer matchType) {
        if (matchType == null) {
            return "";
        }
        return matchType == 1 ? "自动" : "手工";
    }
}
