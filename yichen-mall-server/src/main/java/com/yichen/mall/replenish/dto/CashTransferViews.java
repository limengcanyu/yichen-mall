package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 账户间转账（M74）的返回结构。
 *
 * <p>四条口径：
 * <ol>
 *   <li><b>一张单覆盖双边</b>：列表一行就是一次搬钱，转出/转入账户都存在同一行里；</li>
 *   <li><b>搬钱不改全店金额</b>：区间合计里「转出」「转入」是同一批有效单的两侧，两者必然相等；</li>
 *   <li><b>撤销不改金额</b>：已撤销行仍在列表里看得见（否则对不出账），只是不计入合计；</li>
 *   <li><b>账户名是快照</b>：账户改名不回刷历史转账。</li>
 * </ol>
 */
public final class CashTransferViews {

    public static final int STATUS_ACTIVE = 0;
    public static final int STATUS_VOIDED = 1;

    private CashTransferViews() {
    }

    /** 列表：分页 + 区间合计 + 转账行。 */
    public record ListView(
            @Schema(description = "页码", example = "1") long pageNo,
            @Schema(description = "每页条数", example = "20") long pageSize,
            @Schema(description = "总条数（区间内，含已撤销）", example = "3") long total,
            @Schema(description = "区间合计") Totals totals,
            @Schema(description = "转账行") List<Row> rows) {
    }

    /** 区间合计：转出与转入是同一批有效单的两侧，恒相等。 */
    public record Totals(
            @Schema(description = "区间起（含）", example = "2026-11-30") LocalDate from,
            @Schema(description = "区间止（含）", example = "2026-12-29") LocalDate to,
            @Schema(description = "区间转出合计（有效单）", example = "35000.00") BigDecimal turnedOut,
            @Schema(description = "区间转入合计（有效单，必然等于转出）", example = "35000.00") BigDecimal turnedIn,
            @Schema(description = "有效转账笔数", example = "3") long transferCount,
            @Schema(description = "已撤销笔数", example = "1") long voidedCount) {
    }

    /** 转账一行。 */
    public record Row(
            @Schema(description = "转账 ID", example = "1") Long id,
            @Schema(description = "转账单号：ZZ+yyyyMMdd+6 位", example = "ZZ20261229000001") String transferNo,
            @Schema(description = "转出账户 ID", example = "1") Long fromAccountId,
            @Schema(description = "转出账户名称快照", example = "微信零钱") String fromAccountName,
            @Schema(description = "转入账户 ID", example = "2") Long toAccountId,
            @Schema(description = "转入账户名称快照", example = "招商银行基本户") String toAccountName,
            @Schema(description = "转账金额", example = "30000.00") BigDecimal amount,
            @Schema(description = "转账日期", example = "2026-12-29") LocalDate transferDate,
            @Schema(description = "经办人", example = "张三") String handler,
            @Schema(description = "状态：0 有效 / 1 已撤销", allowableValues = {"0", "1"}, example = "0") int status,
            @Schema(description = "状态文案", example = "有效") String statusLabel,
            @Schema(description = "撤销原因；未撤销为 null") String voidReason,
            @Schema(description = "撤销时间；未撤销为 null") LocalDateTime voidedAt,
            @Schema(description = "备注") String remark) {
    }

    /** 详情：转账单 + 两个账户的当前余额（账户已删则为 null）。 */
    public record Detail(
            @Schema(description = "转账行") Row row,
            @Schema(description = "转出账户当前余额；账户已删除为 null", example = "20000.00")
            BigDecimal fromBalance,
            @Schema(description = "转入账户当前余额；账户已删除为 null", example = "77000.00")
            BigDecimal toBalance) {
    }

    public static String statusLabelOf(int status) {
        return status == STATUS_VOIDED ? "已撤销" : "有效";
    }
}
