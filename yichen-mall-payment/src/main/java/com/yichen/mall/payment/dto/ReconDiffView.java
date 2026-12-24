package com.yichen.mall.payment.dto;

import com.yichen.mall.payment.entity.ReconDiff;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 对账差异展示视图（M54）。
 *
 * <p>{@code diffAmount} 带符号（渠道 − 库内）：负数代表渠道少记、正数代表渠道多记，
 * 前端不要取绝对值，方向本身就是排查线索。
 */
@Schema(description = "对账差异：类型、两侧单号与金额、差额、处理状态与留痕")
public record ReconDiffView(
        @Schema(description = "差异 ID", example = "1") Long id,
        @Schema(description = "所属批次 ID", example = "1") Long batchId,
        @Schema(description = "差异类型：1 渠道独有 2 库内独有 3 金额不符", example = "3") Integer diffType,
        @Schema(description = "差异类型名称", example = "金额不符") String diffTypeLabel,
        @Schema(description = "库内支付单号", example = "PAY20261224000001") String payNo,
        @Schema(description = "订单号", example = "Y20261224000001") String orderNo,
        @Schema(description = "渠道流水号", example = "MOCKPAY20261224000001") String channelTradeNo,
        @Schema(description = "库内金额（缺失侧记 0）", example = "329.00") BigDecimal localAmount,
        @Schema(description = "渠道金额（缺失侧记 0）", example = "329.01") BigDecimal channelAmount,
        @Schema(description = "差额 = 渠道 - 库内（带符号）", example = "0.01") BigDecimal diffAmount,
        @Schema(description = "状态：0 待处理 1 已处理 2 已忽略", example = "0") Integer status,
        @Schema(description = "状态名称", example = "待处理") String statusLabel,
        @Schema(description = "处理人", example = "admin") String handledBy,
        @Schema(description = "处理时间") LocalDateTime handledAt,
        @Schema(description = "处理备注", example = "渠道补单，线下入账") String remark) {

    /** 类型名称：唯一实现。 */
    public static String typeLabelOf(Integer diffType) {
        if (diffType == null) {
            return "未知";
        }
        return switch (diffType) {
            case 1 -> "渠道独有";
            case 2 -> "库内独有";
            case 3 -> "金额不符";
            default -> "未知";
        };
    }

    /** 处理状态名称：唯一实现。 */
    public static String statusLabelOf(Integer status) {
        if (status == null) {
            return "未知";
        }
        return switch (status) {
            case 0 -> "待处理";
            case 1 -> "已处理";
            case 2 -> "已忽略";
            default -> "未知";
        };
    }

    public static ReconDiffView of(ReconDiff diff) {
        return new ReconDiffView(
                diff.getId(), diff.getBatchId(), diff.getDiffType(), typeLabelOf(diff.getDiffType()),
                diff.getPayNo(), diff.getOrderNo(), diff.getChannelTradeNo(),
                diff.getLocalAmount(), diff.getChannelAmount(), diff.getDiffAmount(),
                diff.getStatus(), statusLabelOf(diff.getStatus()),
                diff.getHandledBy(), diff.getHandledAt(), diff.getRemark());
    }
}
