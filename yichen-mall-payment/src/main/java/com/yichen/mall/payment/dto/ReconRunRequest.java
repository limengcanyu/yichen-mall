package com.yichen.mall.payment.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 执行对账请求（M54）。
 *
 * <p>{@code inject} 只在模拟渠道（mock）下生效：逗号分隔的 {@code channelOnly} /
 * {@code localOnly} / {@code amountMismatch}，用于演示与回归造差异；不传即「只比不注入」。
 */
@Schema(description = "执行对账请求：按渠道与账期拉渠道账单，与库内成功支付单逐笔比对")
public class ReconRunRequest {

    @Schema(description = "支付渠道编码", example = "mock", allowableValues = {"mock", "wechat", "alipay"})
    @NotBlank(message = "支付渠道不能为空")
    @Size(max = 16, message = "支付渠道最多 16 字符")
    private String channel;

    @Schema(description = "账期日（含当天全天），格式 yyyy-MM-dd", example = "2026-12-23")
    @NotNull(message = "账期日不能为空")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate reconDate;

    @Schema(description = "差异注入标记，仅模拟渠道生效：channelOnly,localOnly,amountMismatch",
            example = "channelOnly,amountMismatch")
    @Size(max = 64, message = "差异注入标记最多 64 字符")
    private String inject;

    @Schema(description = "备注，最长 200 字", example = "每日例行对账", maxLength = 200)
    private String remark;

    public String getChannel() {
        return channel;
    }

    public void setChannel(String channel) {
        this.channel = channel;
    }

    public LocalDate getReconDate() {
        return reconDate;
    }

    public void setReconDate(LocalDate reconDate) {
        this.reconDate = reconDate;
    }

    public String getInject() {
        return inject;
    }

    public void setInject(String inject) {
        this.inject = inject;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
