package com.yichen.mall.trade.dto;

import com.yichen.mall.trade.entity.Settlement;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 结算单展示视图（M51）。
 *
 * <p>{@code partial} 是「区间还没走完」的提示：结算区间包含今天或未来时，
 * 今天的付款/退款还在继续发生，这张单的金额只是当下快照，不适合拿去对账。
 */
@Schema(description = "结算单：区间、订单数与 GMV、退款数与金额、净 GMV、佣金率快照与应结金额")
public record SettlementView(
        @Schema(description = "结算单 ID", example = "1") Long id,
        @Schema(description = "结算单号", example = "ST20261224000001") String settleNo,
        @Schema(description = "区间开始（含）", example = "2026-11-01") LocalDate periodStart,
        @Schema(description = "区间结束（不含）", example = "2026-12-01") LocalDate periodEnd,
        @Schema(description = "区间内已付款订单数", example = "12") Integer orderCount,
        @Schema(description = "区间内实付金额之和（按 pay_time 归集）", example = "35999.00") BigDecimal gmv,
        @Schema(description = "区间内已完成退款单数", example = "1") Integer refundCount,
        @Schema(description = "区间内已退款金额之和（按退款完成时间归集）", example = "3999.00")
        BigDecimal refundAmount,
        @Schema(description = "净 GMV = max(gmv - refundAmount, 0)", example = "32000.00") BigDecimal netGmv,
        @Schema(description = "佣金率快照（生成时读配置）", example = "0.0200") BigDecimal commissionRate,
        @Schema(description = "佣金 = netGmv × commissionRate", example = "640.00") BigDecimal commissionAmount,
        @Schema(description = "应结金额 = netGmv - commissionAmount", example = "31360.00") BigDecimal settleAmount,
        @Schema(description = "状态：0 待确认 1 已确认 2 已作废", example = "0") Integer status,
        @Schema(description = "状态名称", example = "待确认") String statusLabel,
        @Schema(description = "确认人或作废操作人", example = "admin") String settledBy,
        @Schema(description = "确认或作废时间") LocalDateTime settledAt,
        @Schema(description = "备注", example = "2026 年 11 月结算") String remark,
        @Schema(description = "区间是否还没走完（含今天或未来，金额只是当下快照）", example = "false")
        Boolean partial,
        @Schema(description = "创建时间") LocalDateTime createdAt) {

    /** 状态名称：唯一实现，前后端文案同源。 */
    public static String labelOf(Integer status) {
        if (status == null) {
            return "未知";
        }
        return switch (status) {
            case 0 -> "待确认";
            case 1 -> "已确认";
            case 2 -> "已作废";
            default -> "未知";
        };
    }

    /** 区间最后一天（展示用：periodEnd 是次日）。 */
    public static LocalDate lastDay(LocalDate periodEnd) {
        return periodEnd == null ? null : periodEnd.minusDays(1);
    }

    public static SettlementView of(Settlement settlement, boolean partial) {
        return new SettlementView(
                settlement.getId(),
                settlement.getSettleNo(),
                settlement.getPeriodStart(),
                settlement.getPeriodEnd(),
                settlement.getOrderCount(),
                settlement.getGmv(),
                settlement.getRefundCount(),
                settlement.getRefundAmount(),
                settlement.getNetGmv(),
                settlement.getCommissionRate(),
                settlement.getCommissionAmount(),
                settlement.getSettleAmount(),
                settlement.getStatus(),
                labelOf(settlement.getStatus()),
                settlement.getSettledBy(),
                settlement.getSettledAt(),
                settlement.getRemark(),
                partial,
                settlement.getCreatedAt());
    }
}
