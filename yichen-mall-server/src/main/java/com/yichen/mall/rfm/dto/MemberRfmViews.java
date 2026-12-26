package com.yichen.mall.rfm.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;

/**
 * 会员 RFM 分层的响应体（M67）。
 *
 * <p>纯读视图：库里没有对应的表或列，全部由 {@code RfmService} 从 {@code oms_order}
 * （净额与支付时间）与 {@code ums_member}（主档）现算，**分群结果不落库**。
 *
 * <p>口径延续 M61 的「空 ≠ 0」：无活跃会员时 {@code avgAmount} 与 {@code thresholds} 为
 * {@code null}（「算不出」），不写 {@code 0.00} / {@code 0}；单个分群无会员时金额仍为
 * {@code 0.00}（「有行且确实是零」）。
 */
public final class MemberRfmViews {

    private MemberRfmViews() {
    }

    /** 中位数阈值：无活跃会员时三项全为 null（页面走空态，不显示「0 天 / 0 单」）。 */
    public record Thresholds(
            @Schema(description = "R 阈值：距今天数不大于它算「近」", example = "23") Integer rDays,
            @Schema(description = "F 阈值：有效订单数不小于它算「高频」", example = "1") Long fOrders,
            @Schema(description = "M 阈值：净消费不小于它算「高价值」", example = "268.00")
            BigDecimal mAmount) {
    }

    /** 一个分群：8 群 + 「本期未消费」共 9 行，顺序固定。 */
    public record SegmentRow(
            @Schema(description = "分群编码", example = "CHAMPION",
                    allowableValues = {"CHAMPION", "LOYAL", "POTENTIAL", "AT_RISK", "VALUE", "KEEP",
                            "DEVELOP", "HIBERNATE", "LAPSED"}) String code,
            @Schema(description = "分群名称", example = "重要价值客户") String name,
            @Schema(description = "该群会员数", example = "12") long memberCount,
            @Schema(description = "该群会员占比（%，1 位小数）", example = "8.8") BigDecimal memberPercent,
            @Schema(description = "该群净消费合计（本期未消费恒 0.00）", example = "52310.00")
            BigDecimal netAmount,
            @Schema(description = "该群净额占比（%，1 位小数）", example = "40.8") BigDecimal amountPercent,
            @Schema(description = "该群人均净额（2 位小数）", example = "4359.17") BigDecimal avgAmount,
            @Schema(description = "建议动作（每个群一句，唯一文案实现）", example = "重点维护：新品首发与专属权益优先给他")
            String action) {
    }

    /** 分群汇总：{@code Σ segments[].memberCount = memberTotal}、{@code Σ netAmount = amountTotal}。 */
    public record Summary(
            @Schema(description = "统计窗口天数：30 / 90 / 180", example = "90") int days,
            @Schema(description = "窗口显示名", example = "近 90 天") String label,
            @Schema(description = "窗口起点（含），yyyy-MM-dd HH:mm", example = "2026-09-27 10:20")
            String start,
            @Schema(description = "窗口终点（不含），yyyy-MM-dd HH:mm", example = "2026-12-26 10:20")
            String end,
            @Schema(description = "会员总数（含本期未消费）", example = "521") long memberTotal,
            @Schema(description = "本期有有效购买的会员数", example = "137") long activeCount,
            @Schema(description = "本期未消费会员数", example = "384") long lapsedCount,
            @Schema(description = "本期净消费合计（含运费、扣退款）", example = "128340.50")
            BigDecimal amountTotal,
            @Schema(description = "活跃会员人均净额；无活跃会员时为 null", example = "936.79")
            BigDecimal avgAmount,
            @Schema(description = "中位数阈值；无活跃会员时三项全 null") Thresholds thresholds,
            @Schema(description = "九个分群（顺序固定：CHAMPION → … → HIBERNATE → LAPSED）")
            List<SegmentRow> segments) {
    }

    /** 群内会员一行：{@code LAPSED} 群 {@code rDays} 为 null、{@code orders = 0}。 */
    public record MemberRowView(
            @Schema(description = "会员 ID", example = "12") Long memberId,
            @Schema(description = "手机号", example = "13900008888") String phone,
            @Schema(description = "昵称", example = "演示会员") String nickname,
            @Schema(description = "状态：1 启用 0 禁用", example = "1") Integer status,
            @Schema(description = "等级名（按成长值现算）", example = "白银会员") String levelName,
            @Schema(description = "最近一次有效购买距今天数（自然日）；本期未消费为 null", example = "71")
            Integer rDays,
            @Schema(description = "本期有效购买笔数（净额 > 0 的订单）", example = "1") long orders,
            @Schema(description = "本期净消费（含运费、扣退款）", example = "3120.00") BigDecimal netAmount,
            @Schema(description = "最近一次有效购买的支付时间；本期未消费为 null")
            String lastPayTime,
            @Schema(description = "注册时间（LAPSED 群按它降序，页面在未消费时展示它）",
                    example = "2026-03-11 15:04") String createdAt) {
    }

    /** 群内会员清单。 */
    public record MemberListView(
            @Schema(description = "分群编码", example = "AT_RISK") String segment,
            @Schema(description = "分群名称", example = "重要挽留客户") String segmentName,
            @Schema(description = "统计窗口天数", example = "90") int days,
            @Schema(description = "返回条数上限（1~50）", example = "20") int limit,
            @Schema(description = "该群会员数（可能大于 items 长度）", example = "37") long memberCount,
            @Schema(description = "会员行：8 群按净额降序，LAPSED 按注册时间降序")
            List<MemberRowView> items) {
    }

    /** 单会员逐月净额：点集恒为 {@code months} 个（空月补 0.00）。 */
    public record MonthPoint(
            @Schema(description = "月份，yyyy-MM", example = "2026-12") String month,
            @Schema(description = "显示名", example = "12月") String label,
            @Schema(description = "该月净消费（空月 0.00）", example = "3120.00") BigDecimal netAmount) {
    }

    /** 最近订单一行（含已退款单，{@code refundedAmount > 0} 会让运营看到退款事实）。 */
    public record RecentOrder(
            @Schema(description = "订单号", example = "SO202612260001") String orderNo,
            @Schema(description = "支付时间", example = "2026-12-26 09:00") String payTime,
            @Schema(description = "实付金额", example = "120.00") BigDecimal payAmount,
            @Schema(description = "已退金额", example = "0.00") BigDecimal refundedAmount,
            @Schema(description = "订单状态码", example = "3") Integer status,
            @Schema(description = "订单状态（管理端口径）", example = "已完成") String statusLabel) {
    }

    /** 单会员 RFM 画像。 */
    public record Profile(
            @Schema(description = "会员 ID", example = "12") Long memberId,
            @Schema(description = "手机号", example = "13900008888") String phone,
            @Schema(description = "昵称", example = "演示会员") String nickname,
            @Schema(description = "状态：1 启用 0 禁用", example = "1") Integer status,
            @Schema(description = "等级名（按成长值现算）", example = "白银会员") String levelName,
            @Schema(description = "成长值", example = "3120") long growth,
            @Schema(description = "积分余额（可用 = 余额 − 冻结）", example = "420") long points,
            @Schema(description = "分群编码", example = "AT_RISK") String segment,
            @Schema(description = "分群名称", example = "重要挽留客户") String segmentName,
            @Schema(description = "最近一次有效购买距今天数；本期未消费为 null", example = "71") Integer rDays,
            @Schema(description = "本期有效购买笔数", example = "1") long orders,
            @Schema(description = "本期净消费", example = "3120.00") BigDecimal netAmount,
            @Schema(description = "中位数阈值；无活跃会员时三项全 null") Thresholds thresholds,
            @Schema(description = "近 N 个自然月的净消费点集（恒 N 个）") List<MonthPoint> months,
            @Schema(description = "最近 10 单（含已退款单）") List<RecentOrder> recentOrders) {
    }
}
