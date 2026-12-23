package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 批量处理售后：单张单的处理结果。
 *
 * <p>三种 {@code result} 的区别是运营最关心的：
 * <ul>
 *   <li>{@code SUCCESS} 已按动作推进；</li>
 *   <li>{@code SKIPPED} 进批量前状态就不符（例如别人已经处理过），本次**没有下发状态更新**；</li>
 *   <li>{@code FAILED} 真的尝试了但业务失败（额度不足、并发被抢等），{@code message} 是失败原因。</li>
 * </ul>
 */
@Schema(description = "批量处理售后：单张单的结果")
public class BatchRefundItem {

    public static final String SUCCESS = "SUCCESS";
    public static final String SKIPPED = "SKIPPED";
    public static final String FAILED = "FAILED";

    @Schema(description = "售后单 ID", example = "101")
    private Long id;

    @Schema(description = "售后单号", example = "RF20261223001")
    private String refundNo;

    @Schema(description = "处理结果", example = "SUCCESS",
            allowableValues = {"SUCCESS", "SKIPPED", "FAILED"})
    private String result;

    @Schema(description = "处理后的售后单状态码；不存在或未查到时为 null",
            example = "1", allowableValues = {"0", "1", "2", "3", "4", "5", "6", "7", "8"})
    private Integer statusAfter;

    @Schema(description = "一句话说明：成功时是结果状态，跳过/失败时是原因",
            example = "已退款")
    private String message;

    public static BatchRefundItem of(Long id, String refundNo, String result,
                                     Integer statusAfter, String message) {
        BatchRefundItem item = new BatchRefundItem();
        item.id = id;
        item.refundNo = refundNo;
        item.result = result;
        item.statusAfter = statusAfter;
        item.message = message;
        return item;
    }

    public Long getId() {
        return id;
    }

    public String getRefundNo() {
        return refundNo;
    }

    public String getResult() {
        return result;
    }

    public Integer getStatusAfter() {
        return statusAfter;
    }

    public String getMessage() {
        return message;
    }

    public void setStatusAfter(Integer statusAfter) {
        this.statusAfter = statusAfter;
    }

    public void setMessage(String message) {
        this.message = message;
    }
}
