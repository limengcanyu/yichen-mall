package com.yichen.mall.product.dto;

/**
 * 导入报告里的一条问题（错误或警告）：行号、字段、原因，前端直接渲染成表。
 */
public class ImportIssue {

    /** 数据行序号（表头为第 1 行，第一条数据为第 2 行），与用户在 Excel 里看到的行号一致。 */
    private int line;

    private String field;

    private String message;

    public ImportIssue() {
    }

    public ImportIssue(int line, String field, String message) {
        this.line = line;
        this.field = field;
        this.message = message;
    }

    public int getLine() {
        return line;
    }

    public void setLine(int line) {
        this.line = line;
    }

    public String getField() {
        return field;
    }

    public void setField(String field) {
        this.field = field;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }
}
