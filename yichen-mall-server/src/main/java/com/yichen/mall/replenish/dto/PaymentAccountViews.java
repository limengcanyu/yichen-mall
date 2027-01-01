package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 付款账户与资金日记账（M72 起，M73 扩为四来源，M74 扩为六来源）的返回结构。
 *
 * <p>六条口径：
 * <ol>
 *   <li><b>余额现算不落列</b>：{@code balance = openingBalance + receivedAmount − paidAmount − expenseAmount
 *       + transferInAmount − transferOutAmount}，撤销付款 / 费用 / 转账与退款自动回加，不写反向流水；</li>
 *   <li><b>搬钱不改全店金额</b>：转入与转出是同一批转账单的两侧，{@code Σ转入 = Σ转出}，
 *       所以「余额合计」不因账户间调拨而变；</li>
 *   <li><b>未归户的款项不进任何账户</b>：付款与回款都只出现在全店口径里，「余额合计」不含；</li>
 *   <li><b>流水含已撤销行</b>：撤销只在状态列标注，否则账面差额查不出原因；</li>
 *   <li><b>账号只回末四位</b>：库里明文存，接口一律 {@code **** 1234}；</li>
 *   <li><b>日记账逐日累加</b>：区间首日的「日初」= 账户期初 + 区间之前净流量，
 *       末日期末必须等于账户当前余额（不变量 I1）。</li>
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

    /** 全店 KPI：四来源的账户口径与全店口径，差量就是「未归户」。 */
    public record Totals(
            @Schema(description = "区间天数的取值：30 / 90 / 180（回落 30）", example = "30") int days,
            @Schema(description = "区间显示名", example = "近 30 天") String label,
            @Schema(description = "账户总数（含停用）", example = "3") long accountCount,
            @Schema(description = "启用账户数", example = "3") long enabledCount,
            @Schema(description = "余额合计 = Σ（期初 + 已收 − 已付 − 费用 + 转入 − 转出）", example = "56400.00")
            BigDecimal balanceTotal,
            @Schema(description = "已付合计 = Σ 各账户有效付款金额", example = "600.00") BigDecimal paidTotal,
            @Schema(description = "全店已付累计（含未指定账户的付款）", example = "900.00") BigDecimal shopPaidTotal,
            @Schema(description = "已收合计 = Σ 各账户回款净额（成功支付 − 订单已退）", example = "1200.00")
            BigDecimal receivedTotal,
            @Schema(description = "费用合计 = Σ 各账户有效费用", example = "3200.00") BigDecimal expenseTotal,
            @Schema(description = "全店已收累计（含未归户的成功支付单）", example = "1500.00")
            BigDecimal shopReceivedTotal,
            @Schema(description = "未归户回款 = 全店已收 − 账户已收", example = "300.00")
            BigDecimal unassignedReceived,
            @Schema(description = "区间流入：窗口内回款净额（含未归户）", example = "1200.00")
            BigDecimal windowReceived,
            @Schema(description = "区间流出：窗口内有效付款合计（含未归户付款）", example = "600.00")
            BigDecimal windowPaid,
            @Schema(description = "区间费用：窗口内有效费用合计", example = "3200.00") BigDecimal windowExpense,
            @Schema(description = "区间转入：窗口内有效转入合计", example = "30000.00")
            BigDecimal windowTransferIn,
            @Schema(description = "区间转出：窗口内有效转出合计（恒等于区间转入）", example = "30000.00")
            BigDecimal windowTransferOut,
            @Schema(description = "区间净流量 = 流入 + 转入 − 流出 − 费用 − 转出", example = "-2600.00")
            BigDecimal windowNet) {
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
            @Schema(description = "绑定收款渠道：mock/wechat/alipay，空 = 不接收回款", example = "wechat")
            String channelCode,
            @Schema(description = "渠道文案", example = "微信支付") String channelLabel,
            @Schema(description = "期初余额", example = "50000.00") BigDecimal openingBalance,
            @Schema(description = "期初日期（流水区间默认左界）", example = "2026-01-01") LocalDate openingDate,
            @Schema(description = "已付合计（只算有效付款单）", example = "300.00") BigDecimal paidAmount,
            @Schema(description = "已收合计（回款净额 = 成功支付 − 订单已退）", example = "1200.00")
            BigDecimal receivedAmount,
            @Schema(description = "费用合计（只算有效费用）", example = "3200.00") BigDecimal expenseAmount,
            @Schema(description = "转入合计（只算有效转账，本账户作为转入方）", example = "35000.00")
            BigDecimal transferInAmount,
            @Schema(description = "转出合计（只算有效转账，本账户作为转出方）", example = "5000.00")
            BigDecimal transferOutAmount,
            @Schema(description = "预付支出合计（M84，只算有效预付单；冲抵不重复计）", example = "2000.00")
            BigDecimal prepaidAmount,
            @Schema(description = "预付退回合计（M85，只算有效退回单，流入方向）", example = "700.00")
            BigDecimal refundedAmount,
            @Schema(description = "当前余额 = 期初 + 已收 − 已付（现金口径）− 费用 + 转入 − 转出 − 预付 + 退回（可为负）",
                    example = "45700.00") BigDecimal balance,
            @Schema(description = "有效付款笔数", example = "1") long paymentCount,
            @Schema(description = "状态：1 启用 / 2 停用", allowableValues = {"1", "2"}, example = "1") int status,
            @Schema(description = "状态文案", example = "启用") String statusLabel,
            @Schema(description = "排序", example = "10") Integer sortNo,
            @Schema(description = "备注") String remark,
            @Schema(description = "已结账截止日（M75）：该日及之前的记账被锁；从未结账为 null",
                    example = "2026-12-29") LocalDate closedUntil) {
    }

    /** 详情：账户行 + 最近流水（默认 10 笔）。 */
    public record Detail(
            @Schema(description = "账户行（含余额与三来源合计）") Row account,
            @Schema(description = "最近流水（时间倒序，含已撤销）") List<Flow> recentFlows) {
    }

    /** 账户流水一页（M73 起多来源合并，M74 加转账）。 */
    public record FlowList(
            @Schema(description = "账户 ID", example = "1") long accountId,
            @Schema(description = "区间起（含）", example = "2026-01-01") LocalDate from,
            @Schema(description = "区间止（含）", example = "2026-12-28") LocalDate to,
            @Schema(description = "当前余额（不受区间影响）", example = "47700.00") BigDecimal balance,
            @Schema(description = "已付合计（不受区间影响；M84 起为现金口径，已扣预付冲抵）", example = "300.00")
            BigDecimal paidTotal,
            @Schema(description = "已收合计（不受区间影响）", example = "1200.00") BigDecimal receivedTotal,
            @Schema(description = "费用合计（不受区间影响）", example = "3200.00") BigDecimal expenseTotal,
            @Schema(description = "转入合计（不受区间影响）", example = "35000.00") BigDecimal transferInTotal,
            @Schema(description = "转出合计（不受区间影响）", example = "5000.00") BigDecimal transferOutTotal,
            @Schema(description = "预付支出合计（不受区间影响，M84）", example = "2000.00") BigDecimal prepaidTotal,
            @Schema(description = "预付退回合计（不受区间影响，M85，流入方向）", example = "700.00")
            BigDecimal refundedTotal,
            @Schema(description = "页码", example = "1") long pageNo,
            @Schema(description = "每页条数", example = "20") long pageSize,
            @Schema(description = "总条数（区间内，含已撤销）", example = "1") long total,
            @Schema(description = "流水行") List<Flow> rows) {

        /** M85 之前（无退回合计）的兼容构造：{@code refundedTotal = 0.00}。 */
        public FlowList(long accountId, LocalDate from, LocalDate to, BigDecimal balance,
                        BigDecimal paidTotal, BigDecimal receivedTotal, BigDecimal expenseTotal,
                        BigDecimal transferInTotal, BigDecimal transferOutTotal, BigDecimal prepaidTotal,
                        long pageNo, long pageSize, long total, List<Flow> rows) {
            this(accountId, from, to, balance, paidTotal, receivedTotal, expenseTotal, transferInTotal,
                    transferOutTotal, prepaidTotal, BigDecimal.ZERO.setScale(2), pageNo, pageSize,
                    total, rows);
        }
    }

    /** 流水一行：回款单 / 付款单 / 费用单 / 转账单四选一。 */
    public record Flow(
            @Schema(description = "来源：1 回款 / 2 采购付款 / 3 费用 / 4 转账 / 5 预付 / 7 预付退回",
                    allowableValues = {"1", "2", "3", "4", "5", "7"}, example = "2") int source,
            @Schema(description = "来源文案", example = "采购付款") String sourceLabel,
            @Schema(description = "方向：1 流入 / 2 流出", allowableValues = {"1", "2"}, example = "2")
            int direction,
            @Schema(description = "方向文案", example = "流出") String directionLabel,
            @Schema(description = "来源单据 ID（支付单/付款单/费用单）", example = "8") Long refId,
            @Schema(description = "来源单号", example = "PM20261227000003") String refNo,
            @Schema(description = "发生时间", example = "2026-12-27T10:00:00") LocalDateTime occurredAt,
            @Schema(description = "金额（绝对值）", example = "300.00") BigDecimal amount,
            @Schema(description = "关联方 ID（付款 = 供应商 ID，回款 = 订单 ID）", example = "1") Long partyId,
            @Schema(description = "关联方名称（回款 = 订单号，付款 = 供应商名，费用 = 经办人）",
                    example = "华东数码供应链") String partyName,
            @Schema(description = "来源内分类码：付款 = 方式（1/2/3）、费用 = 科目（1~6/9）、回款 = null",
                    example = "1") Integer method,
            @Schema(description = "分类文案：付款方式 / 费用科目 / 回款渠道", example = "银行转账")
            String methodLabel,
            @Schema(description = "回款渠道：mock/wechat/alipay（只回款行有）", example = "wechat")
            String channelCode,
            @Schema(description = "状态：0 有效 / 1 已撤销（回款恒 0）", allowableValues = {"0", "1"}, example = "0")
            int status,
            @Schema(description = "状态文案", example = "有效") String statusLabel,
            @Schema(description = "撤销时间；未撤销为 null") LocalDateTime voidedAt,
            @Schema(description = "撤销原因；未撤销为 null") String voidReason,
            @Schema(description = "备注") String remark,
            @Schema(description = "付款行：冲销的到货单数；其余来源恒 0", example = "1") int itemCount,
            @Schema(description = "兼容别名（M72 契约）：付款行的付款单 ID；其余来源为 null",
                    example = "8") Long paymentId,
            @Schema(description = "兼容别名（M72 契约）：付款行的供应商名称；其余来源为 null",
                    example = "华东数码供应链") String supplierName) {
    }

    /** 资金日记账（M73）：区间逐日 + 区间合计；M75 起带「已结账」边界与快照对照。 */
    public record Journal(
            @Schema(description = "账户 ID", example = "1") long accountId,
            @Schema(description = "账户名称", example = "招商银行基本户") String accountName,
            @Schema(description = "区间起（含）", example = "2026-12-01") LocalDate from,
            @Schema(description = "区间止（含）", example = "2026-12-29") LocalDate to,
            @Schema(description = "区间期初 = 区间首日前一天的期末", example = "50000.00")
            BigDecimal openingBalance,
            @Schema(description = "区间流入合计", example = "1200.00") BigDecimal inflowTotal,
            @Schema(description = "区间流出合计 = 付款 + 费用", example = "3800.00") BigDecimal outflowTotal,
            @Schema(description = "区间净变动 = 流入 − 流出", example = "-2600.00") BigDecimal netChange,
            @Schema(description = "区间期末余额（必须等于账户当前余额）", example = "47400.00")
            BigDecimal endBalance,
            @Schema(description = "逐日行（含无发生额的日期，全部为 0）") List<JournalDay> rows,
            @Schema(description = "该账户已结账覆盖的最远日期；从未结账为 null", example = "2026-12-29")
            LocalDate closedUntil,
            @Schema(description = "区间内最后一个已结账日的快照期末；区间内无已结账日为 null",
                    example = "47400.00") BigDecimal snapshotClosing,
            @Schema(description = "差异 = 快照期末 − 区间实时期末（跨期退款为正）；无已结账日为 null",
                    example = "0.00") BigDecimal closingVariance) {
    }

    /**
     * 日记账一行（一天）。
     *
     * <p>M75 起：{@code closed} 标记该日是否落在已结账区间内；若该日恰好是某个已结账区间的末日，
     * 再给 {@code snapshotClosing} 与该日的 {@code variance}（快照 − 实时）。
     * <b>其余数字仍是实时重算</b>——快照没有逐日粒度，设计 §4.4 的取舍。
     */
    public record JournalDay(
            @Schema(description = "日期", example = "2026-12-27") LocalDate day,
            @Schema(description = "日初余额", example = "50000.00") BigDecimal opening,
            @Schema(description = "当日流入", example = "1200.00") BigDecimal inflow,
            @Schema(description = "当日流出", example = "300.00") BigDecimal outflow,
            @Schema(description = "日末余额", example = "50900.00") BigDecimal closing,
            @Schema(description = "是否已结账", example = "false") boolean closed,
            @Schema(description = "区间末日快照期末（非已结账末日为 null）", example = "50900.00")
            BigDecimal snapshotClosing,
            @Schema(description = "末日差异 = 快照期末 − 实时日末（非已结账末日为 null）", example = "0.00")
            BigDecimal variance) {
    }

    /**
     * 区间摘要（M75）：结账快照与日记账共用同一份算式。
     *
     * <p>{@code closingBalance} = {@code openingBalance + inflow − outflow}，
     * 五来源分项回款净额 / 付款 / 费用 / 转入 / 转出各一列，用来回答「这一期这个数是怎么来的」。
     */
    public record RangeSummary(
            @Schema(description = "账户 ID", example = "1") long accountId,
            @Schema(description = "区间起（含）", example = "2026-12-01") LocalDate from,
            @Schema(description = "区间止（含）", example = "2026-12-31") LocalDate to,
            @Schema(description = "区间首日日初", example = "50000.00") BigDecimal openingBalance,
            @Schema(description = "区间流入（回款净额 + 转入 + 预付退回）", example = "1200.00")
            BigDecimal inflow,
            @Schema(description = "区间流出（付款 + 费用 + 转出）", example = "3800.00") BigDecimal outflow,
            @Schema(description = "区间末日日末", example = "47400.00") BigDecimal closingBalance,
            @Schema(description = "回款净额", example = "1200.00") BigDecimal receivedAmount,
            @Schema(description = "有效付款", example = "300.00") BigDecimal paidAmount,
            @Schema(description = "有效费用", example = "800.00") BigDecimal expenseAmount,
            @Schema(description = "有效转入", example = "30000.00") BigDecimal transferIn,
            @Schema(description = "有效转出", example = "27000.00") BigDecimal transferOut,
            @Schema(description = "预付支出（M84）", example = "2000.00") BigDecimal prepaidAmount,
            @Schema(description = "预付退回（M85，计入流入）", example = "700.00")
            BigDecimal prepaidRefundAmount,
            @Schema(description = "区间天数（含两端）", example = "31") int dayCount) {

        /** 兼容构造（M84 期间的老签名，只有预付）：预付退回按 0.00 计，只给单测用。 */
        public RangeSummary(long accountId, LocalDate from, LocalDate to, BigDecimal openingBalance,
                            BigDecimal inflow, BigDecimal outflow, BigDecimal closingBalance,
                            BigDecimal receivedAmount, BigDecimal paidAmount, BigDecimal expenseAmount,
                            BigDecimal transferIn, BigDecimal transferOut, BigDecimal prepaidAmount,
                            int dayCount) {
            this(accountId, from, to, openingBalance, inflow, outflow, closingBalance, receivedAmount,
                    paidAmount, expenseAmount, transferIn, transferOut, prepaidAmount,
                    BigDecimal.ZERO.setScale(2), dayCount);
        }

        /** 兼容构造（M84 前的老签名）：预付与退回都按 0.00 计，只给单测用。 */
        public RangeSummary(long accountId, LocalDate from, LocalDate to, BigDecimal openingBalance,
                            BigDecimal inflow, BigDecimal outflow, BigDecimal closingBalance,
                            BigDecimal receivedAmount, BigDecimal paidAmount, BigDecimal expenseAmount,
                            BigDecimal transferIn, BigDecimal transferOut, int dayCount) {
            this(accountId, from, to, openingBalance, inflow, outflow, closingBalance, receivedAmount,
                    paidAmount, expenseAmount, transferIn, transferOut, BigDecimal.ZERO.setScale(2),
                    BigDecimal.ZERO.setScale(2), dayCount);
        }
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

    /** 渠道文案：空 = 不接收回款（页面显示 —）。 */
    public static String channelLabelOf(String channelCode) {
        if (channelCode == null || channelCode.isBlank()) {
            return null;
        }
        return switch (channelCode) {
            case "mock" -> "模拟支付";
            case "wechat" -> "微信支付";
            case "alipay" -> "支付宝";
            default -> channelCode;
        };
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
