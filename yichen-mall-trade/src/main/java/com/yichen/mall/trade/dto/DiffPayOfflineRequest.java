package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 商家标记「线下已收款」：用于微信/支付宝之外的转账、现金等场景。
 */
@Schema(description = "线下已收补款")
public class DiffPayOfflineRequest {

    @Schema(description = "收款备注（方式/流水号）", example = "微信转账 202612200001",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请填写收款备注")
    @Size(max = 200, message = "收款备注不超过 200 字")
    private String note;

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }
}
