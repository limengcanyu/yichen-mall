package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.ArrayList;
import java.util.List;

/**
 * 批量发货的汇总结果（M46）。
 *
 * <p>结构与 M45 的 {@link BatchRefundResult} **同构**（{@code requested/succeeded/skipped/failed/items[]}），
 * 管理端结果弹层可以共用同一套渲染口径；恒满足
 * {@code succeeded + skipped + failed == requested}，{@code items} 保持**文件行顺序**。
 */
@Schema(description = "批量发货的汇总结果")
public class ShipImportResult {

    @Schema(description = "本次文件的数据行数", example = "12")
    private int requested;

    @Schema(description = "成功发货数", example = "10")
    private int succeeded;

    @Schema(description = "跳过数（执行前状态不符，未下发更新）", example = "1")
    private int skipped;

    @Schema(description = "失败数（已尝试但失败）", example = "1")
    private int failed;

    @Schema(description = "逐行结果，顺序与文件一致")
    private List<ShipImportItem> items;

    public static ShipImportResult of(List<ShipImportItem> items) {
        ShipImportResult result = new ShipImportResult();
        result.items = items == null ? new ArrayList<>() : items;
        result.requested = result.items.size();
        for (ShipImportItem item : result.items) {
            if (ShipImportItem.SUCCESS.equals(item.getResult())) {
                result.succeeded++;
            } else if (ShipImportItem.SKIPPED.equals(item.getResult())) {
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

    public List<ShipImportItem> getItems() {
        return items;
    }
}
