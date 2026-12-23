package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.ArrayList;
import java.util.List;

/**
 * 批量处理售后的汇总结果。
 *
 * <p>恒满足 {@code succeeded + skipped + failed == requested}；逐单结果按请求顺序返回（去重后）。
 */
@Schema(description = "批量处理售后的汇总结果")
public class BatchRefundResult {

    @Schema(description = "本次请求的售后单数（去重后）", example = "3")
    private int requested;

    @Schema(description = "成功数", example = "2")
    private int succeeded;

    @Schema(description = "跳过数（处理前状态已不符）", example = "1")
    private int skipped;

    @Schema(description = "失败数（已尝试但业务失败）", example = "0")
    private int failed;

    @Schema(description = "逐单结果，顺序与请求一致")
    private List<BatchRefundItem> items;

    public static BatchRefundResult of(List<BatchRefundItem> items) {
        BatchRefundResult result = new BatchRefundResult();
        result.items = items == null ? new ArrayList<>() : items;
        result.requested = result.items.size();
        for (BatchRefundItem item : result.items) {
            if (BatchRefundItem.SUCCESS.equals(item.getResult())) {
                result.succeeded++;
            } else if (BatchRefundItem.SKIPPED.equals(item.getResult())) {
                result.skipped++;
            } else {
                result.failed++;
            }
        }
        return result;
    }

    public int getRequested() {
        return requested;
    }

    public int getSucceeded() {
        return succeeded;
    }

    public int getSkipped() {
        return skipped;
    }

    public int getFailed() {
        return failed;
    }

    public List<BatchRefundItem> getItems() {
        return items;
    }
}
