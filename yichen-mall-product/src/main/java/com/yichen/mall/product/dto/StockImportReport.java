package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.ArrayList;
import java.util.List;

/**
 * 库存批量调整的预检报告（M44-3）：逐行给「当前 → 目标」，有一行无效就整批不能执行。
 */
public class StockImportReport {

    @Schema(description = "逐行结果，顺序与文件一致")
    private List<StockImportRow> rows = new ArrayList<>();

    public void add(StockImportRow row) {
        rows.add(row);
    }

    @Schema(description = "数据行总数（不含表头与空行）", example = "6")
    public int getTotal() {
        return rows.size();
    }

    @Schema(description = "可执行的行数", example = "5")
    public int getValid() {
        return (int) rows.stream().filter(StockImportRow::isValid).count();
    }

    @Schema(description = "不可执行的行数", example = "1")
    public int getInvalid() {
        return getTotal() - getValid();
    }

    public List<StockImportRow> getRows() {
        return rows;
    }

    public void setRows(List<StockImportRow> rows) {
        this.rows = rows;
    }
}
