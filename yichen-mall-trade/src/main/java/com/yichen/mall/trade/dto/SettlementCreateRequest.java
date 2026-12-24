package com.yichen.mall.trade.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

/**
 * 生成结算单请求（M51）。
 *
 * <p>区间是左闭右开：{@code periodStart} 当天 00:00 起、{@code periodEnd} 当天 00:00 止，
 * 与运营看板的区间口径一致（结算单的净 GMV 因此必然等于同区间看板净 GMV）。
 */
@Schema(description = "生成结算单请求：按闭开区间聚合已付款订单与已完成退款，生成后金额不可改")
public class SettlementCreateRequest {

    @Schema(description = "结算区间开始日期（含），格式 yyyy-MM-dd", example = "2026-11-01")
    @NotNull(message = "结算区间开始日期不能为空")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate periodStart;

    @Schema(description = "结算区间结束日期（不含，填最后一天的次日），格式 yyyy-MM-dd", example = "2026-12-01")
    @NotNull(message = "结算区间结束日期不能为空")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate periodEnd;

    @Schema(description = "备注，最长 200 字", example = "2026 年 11 月结算", maxLength = 200)
    private String remark;

    public LocalDate getPeriodStart() {
        return periodStart;
    }

    public void setPeriodStart(LocalDate periodStart) {
        this.periodStart = periodStart;
    }

    public LocalDate getPeriodEnd() {
        return periodEnd;
    }

    public void setPeriodEnd(LocalDate periodEnd) {
        this.periodEnd = periodEnd;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
