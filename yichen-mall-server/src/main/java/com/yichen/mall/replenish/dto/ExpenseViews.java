package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 费用支出（M73）的返回结构。
 *
 * <p>三条口径：
 * <ol>
 *   <li><b>撤销不改金额</b>：已撤销行仍在列表里看得见（否则对不出账），只是不计入合计；</li>
 *   <li><b>合计只算有效费用</b>：{@code status = 0}，与账户余额的「− Σ 有效费用」同一过滤；</li>
 *   <li><b>账户名是快照</b>：账户改名不回刷历史费用单。</li>
 * </ol>
 */
public final class ExpenseViews {

    public static final int STATUS_ACTIVE = 0;
    public static final int STATUS_VOIDED = 1;

    private ExpenseViews() {
    }

    /** 列表：分页 + 区间合计 + 费用行。 */
    public record ListView(
            @Schema(description = "页码", example = "1") long pageNo,
            @Schema(description = "每页条数", example = "20") long pageSize,
            @Schema(description = "总条数（区间内，含已撤销）", example = "5") long total,
            @Schema(description = "区间合计") Totals totals,
            @Schema(description = "费用行") List<Row> rows) {
    }

    /** 区间合计。 */
    public record Totals(
            @Schema(description = "区间起（含）", example = "2026-11-30") LocalDate from,
            @Schema(description = "区间止（含）", example = "2026-12-29") LocalDate to,
            @Schema(description = "有效费用合计（不含已撤销）", example = "3200.00") BigDecimal expenseTotal,
            @Schema(description = "有效费用笔数", example = "4") long expenseCount,
            @Schema(description = "已撤销笔数", example = "1") long voidedCount) {
    }

    /** 费用一行。 */
    public record Row(
            @Schema(description = "费用 ID", example = "1") Long id,
            @Schema(description = "费用单号：FX+yyyyMMdd+6 位", example = "FX20261229000001") String expenseNo,
            @Schema(description = "科目：1 房租 / 2 水电 / 3 工资 / 4 物流 / 5 办公 / 6 营销 / 9 其他",
                    allowableValues = {"1", "2", "3", "4", "5", "6", "9"}, example = "1") int category,
            @Schema(description = "科目文案", example = "房租") String categoryLabel,
            @Schema(description = "支出金额", example = "3000.00") BigDecimal amount,
            @Schema(description = "支出账户 ID", example = "1") Long accountId,
            @Schema(description = "账户名称快照", example = "招商银行基本户") String accountName,
            @Schema(description = "费用发生日期", example = "2026-12-01") LocalDate expenseDate,
            @Schema(description = "经办人", example = "张三") String handler,
            @Schema(description = "状态：0 有效 / 1 已撤销", allowableValues = {"0", "1"}, example = "0") int status,
            @Schema(description = "状态文案", example = "有效") String statusLabel,
            @Schema(description = "撤销原因；未撤销为 null") String voidReason,
            @Schema(description = "撤销时间；未撤销为 null") LocalDateTime voidedAt,
            @Schema(description = "备注") String remark) {
    }

    public static String categoryLabelOf(int category) {
        return switch (category) {
            case 1 -> "房租";
            case 2 -> "水电";
            case 3 -> "工资";
            case 4 -> "物流";
            case 5 -> "办公";
            case 6 -> "营销";
            default -> "其他";
        };
    }

    public static String statusLabelOf(int status) {
        return status == STATUS_VOIDED ? "已撤销" : "有效";
    }
}
