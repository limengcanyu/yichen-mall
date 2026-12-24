package com.yichen.mall.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 处理对账差异请求（M54）。
 *
 * <p>只标记与留痕，不动金额、不动支付单：真要把钱补齐/退回，仍走退款或人工补录流程。
 */
@Schema(description = "处理对账差异：1 标记已处理 / 2 忽略，均写处理人与备注")
public class ReconHandleRequest {

    @Schema(description = "处理动作：1 已处理 2 忽略", example = "1", allowableValues = {"1", "2"})
    @NotNull(message = "处理动作不能为空")
    @Min(value = 1, message = "处理动作只能是 1 或 2")
    @Max(value = 2, message = "处理动作只能是 1 或 2")
    private Integer action;

    @Schema(description = "处理备注，最长 200 字", example = "已联系渠道补单，线下已入账", maxLength = 200)
    @Size(max = 200, message = "备注最多 200 字")
    private String remark;

    public Integer getAction() {
        return action;
    }

    public void setAction(Integer action) {
        this.action = action;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
