package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.ArrayList;
import java.util.List;

/**
 * 批量改价的预检报告（M50）：逐行给「当前价 → 目标价」，有一行无效就整批不能执行。
 */
public class PriceImportReport {

    @Schema(description = "逐行结果，顺序与文件一致")
    private List<PriceImportRow> rows = new ArrayList<>();

    public void add(PriceImportRow row) {
        rows.add(row);
    }

    @Schema(description = "数据行总数（不含表头与空行）", example = "6")
    public int getTotal() {
        return rows.size();
    }

    @Schema(description = "可执行的行数", example = "5")
    public int getValid() {
        return (int) rows.stream().filter(PriceImportRow::isValid).count();
    }

    @Schema(description = "不可执行的行数", example = "1")
    public int getInvalid() {
        return getTotal() - getValid();
    }

    public List<PriceImportRow> getRows() {
        return rows;
    }

    public void setRows(List<PriceImportRow> rows) {
        this.rows = rows;
    }
}
