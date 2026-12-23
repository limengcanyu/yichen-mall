package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.ArrayList;
import java.util.List;

/**
 * 批量发货预览报告（M46）：只校验不落库。
 *
 * <p>{@code total / valid / invalid} 一律**按 rows 现算**——M44-3 踩过的坑是先累加计数、
 * 后把行标为无效，结果 valid 恒 0。这里不存计数字段，只在 getter 里遍历 rows 得出，
 * 从结构上排除「计数与明细不一致」。
 */
@Schema(description = "批量发货预览报告")
public class ShipImportReport {

    @Schema(description = "逐行结果，顺序与文件一致")
    private List<ShipImportRow> rows = new ArrayList<>();

    public void add(ShipImportRow row) {
        rows.add(row);
    }

    @Schema(description = "合计数据行数（跳过全空行）", example = "12")
    public int getTotal() {
        return rows.size();
    }

    @Schema(description = "其中可发货行数", example = "10")
    public int getValid() {
        return (int) rows.stream().filter(ShipImportRow::isValid).count();
    }

    @Schema(description = "其中不可发货行数", example = "2")
    public int getInvalid() {
        return getTotal() - getValid();
    }

    @Schema(description = "可发货行的件数合计（预览卡「合计件数」）", example = "26")
    public int getTotalItems() {
        return rows.stream()
                .filter(ShipImportRow::isValid)
                .mapToInt(row -> row.getItemCount() == null ? 0 : row.getItemCount())
                .sum();
    }

    public List<ShipImportRow> getRows() {
        return rows;
    }
}
