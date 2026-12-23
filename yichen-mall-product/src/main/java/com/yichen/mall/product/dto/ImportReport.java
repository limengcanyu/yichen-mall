package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.ArrayList;
import java.util.List;

/**
 * 商品 CSV 导入的预检报告（M44）：一眼看清「会新建/更新多少、错在哪几行」。
 *
 * <p>预览与执行共用同一份分析结果：预览只回报告不落库，执行时报告里 {@code errors} 非空即整批拒绝。
 */
public class ImportReport {

    @Schema(description = "数据行总数（不含表头与空行）", example = "12")
    private int total;

    @Schema(description = "校验通过的行数", example = "10")
    private int valid;

    @Schema(description = "校验失败的行数", example = "2")
    private int invalid;

    @Schema(description = "将新建的商品数", example = "3")
    private int willCreateSpus;

    @Schema(description = "将更新的商品数", example = "1")
    private int willUpdateSpus;

    @Schema(description = "将新增的规格数", example = "8")
    private int willCreateSkus;

    @Schema(description = "将更新的规格数", example = "2")
    private int willUpdateSkus;

    @Schema(description = "错误列表；非空时不可执行导入")
    private List<ImportIssue> errors = new ArrayList<>();

    @Schema(description = "警告列表；不影响执行，但会提示哪些单元格被忽略了")
    private List<ImportIssue> warnings = new ArrayList<>();

    public void addError(int line, String field, String message) {
        errors.add(new ImportIssue(line, field, message));
    }

    public void addWarning(int line, String field, String message) {
        warnings.add(new ImportIssue(line, field, message));
    }

    /** 错误涉及的行去重数量，用来算 {@code invalid}。 */
    public int errorLines() {
        return (int) errors.stream().map(ImportIssue::getLine).distinct().count();
    }

    public int getTotal() {
        return total;
    }

    public void setTotal(int total) {
        this.total = total;
    }

    public int getValid() {
        return valid;
    }

    public void setValid(int valid) {
        this.valid = valid;
    }

    public int getInvalid() {
        return invalid;
    }

    public void setInvalid(int invalid) {
        this.invalid = invalid;
    }

    public int getWillCreateSpus() {
        return willCreateSpus;
    }

    public void setWillCreateSpus(int willCreateSpus) {
        this.willCreateSpus = willCreateSpus;
    }

    public int getWillUpdateSpus() {
        return willUpdateSpus;
    }

    public void setWillUpdateSpus(int willUpdateSpus) {
        this.willUpdateSpus = willUpdateSpus;
    }

    public int getWillCreateSkus() {
        return willCreateSkus;
    }

    public void setWillCreateSkus(int willCreateSkus) {
        this.willCreateSkus = willCreateSkus;
    }

    public int getWillUpdateSkus() {
        return willUpdateSkus;
    }

    public void setWillUpdateSkus(int willUpdateSkus) {
        this.willUpdateSkus = willUpdateSkus;
    }

    public List<ImportIssue> getErrors() {
        return errors;
    }

    public void setErrors(List<ImportIssue> errors) {
        this.errors = errors;
    }

    public List<ImportIssue> getWarnings() {
        return warnings;
    }

    public void setWarnings(List<ImportIssue> warnings) {
        this.warnings = warnings;
    }
}
