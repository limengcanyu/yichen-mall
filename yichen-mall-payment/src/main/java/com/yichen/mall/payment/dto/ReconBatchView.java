package com.yichen.mall.payment.dto;

import com.yichen.mall.payment.entity.ReconBatch;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 对账批次展示视图（M54）。
 *
 * <p>汇总字段是快照，差异处理不会改动；{@code statusLabel} 与前端文案同源，
 * 前端不要自己再写一套中文映射。
 */
@Schema(description = "对账批次：库内与渠道的笔数金额、一致与差异、状态与执行人")
public record ReconBatchView(
        @Schema(description = "批次 ID", example = "1") Long id,
        @Schema(description = "对账单号", example = "RC20261224000001") String reconNo,
        @Schema(description = "支付渠道", example = "mock") String channel,
        @Schema(description = "账期日", example = "2026-12-23") LocalDate reconDate,
        @Schema(description = "账单来源：1 模拟生成 2 CSV 导入", example = "1") Integer source,
        @Schema(description = "来源名称", example = "模拟生成") String sourceLabel,
        @Schema(description = "库内成功支付单笔数", example = "6") Integer localCount,
        @Schema(description = "库内成功支付金额之和", example = "1994.00") BigDecimal localAmount,
        @Schema(description = "渠道账单笔数", example = "6") Integer channelCount,
        @Schema(description = "渠道账单金额之和", example = "1994.00") BigDecimal channelAmount,
        @Schema(description = "两边都有且金额一致的笔数", example = "6") Integer matchedCount,
        @Schema(description = "差异笔数", example = "0") Integer diffCount,
        @Schema(description = "差异金额绝对值之和", example = "0.00") BigDecimal diffAmount,
        @Schema(description = "状态：0 待处理 1 已平账 2 已处理完 9 已作废", example = "1") Integer status,
        @Schema(description = "状态名称", example = "已平账") String statusLabel,
        @Schema(description = "对账执行人", example = "admin") String operatedBy,
        @Schema(description = "对账执行时间") LocalDateTime operatedAt,
        @Schema(description = "作废人", example = "admin") String voidedBy,
        @Schema(description = "作废时间") LocalDateTime voidedAt,
        @Schema(description = "备注", example = "每日例行对账") String remark,
        @Schema(description = "创建时间") LocalDateTime createdAt) {

    /** 状态名称：唯一实现，与前端同源。 */
    public static String labelOf(Integer status) {
        if (status == null) {
            return "未知";
        }
        return switch (status) {
            case 0 -> "待处理";
            case 1 -> "已平账";
            case 2 -> "已处理完";
            case 9 -> "已作废";
            default -> "未知";
        };
    }

    /** 来源名称。 */
    public static String sourceLabelOf(Integer source) {
        if (source == null) {
            return "未知";
        }
        return switch (source) {
            case 1 -> "模拟生成";
            case 2 -> "CSV 导入";
            default -> "未知";
        };
    }

    public static ReconBatchView of(ReconBatch batch) {
        return new ReconBatchView(
                batch.getId(), batch.getReconNo(), batch.getChannel(), batch.getReconDate(),
                batch.getSource(), sourceLabelOf(batch.getSource()),
                batch.getLocalCount(), batch.getLocalAmount(),
                batch.getChannelCount(), batch.getChannelAmount(),
                batch.getMatchedCount(), batch.getDiffCount(), batch.getDiffAmount(),
                batch.getStatus(), labelOf(batch.getStatus()),
                batch.getOperatedBy(), batch.getOperatedAt(),
                batch.getVoidedBy(), batch.getVoidedAt(),
                batch.getRemark(), batch.getCreatedAt());
    }
}
