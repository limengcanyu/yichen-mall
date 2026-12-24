package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 批量改价的执行结果（M50）：涨/降/未变分开报，运营一眼看出这次改价动了什么。
 */
public class PriceImportResult {

    @Schema(description = "成功改价的规格数（整批事务，要么全部成功要么为 0）", example = "6")
    private int adjusted;

    @Schema(description = "其中涨价的条数", example = "4")
    private int raised;

    @Schema(description = "其中降价的条数", example = "1")
    private int lowered;

    @Schema(description = "其中价格未变的条数（同一份文件重复执行会全部落在这一档）", example = "1")
    private int unchanged;

    public int getAdjusted() {
        return adjusted;
    }

    public void setAdjusted(int adjusted) {
        this.adjusted = adjusted;
    }

    public int getRaised() {
        return raised;
    }

    public void setRaised(int raised) {
        this.raised = raised;
    }

    public int getLowered() {
        return lowered;
    }

    public void setLowered(int lowered) {
        this.lowered = lowered;
    }

    public int getUnchanged() {
        return unchanged;
    }

    public void setUnchanged(int unchanged) {
        this.unchanged = unchanged;
    }
}
