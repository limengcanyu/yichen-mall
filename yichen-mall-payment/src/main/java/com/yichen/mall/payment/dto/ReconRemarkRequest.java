package com.yichen.mall.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/**
 * 作废对账批次请求（M54）：备注可选，作废会写操作人与时间。
 */
@Schema(description = "作废对账批次：备注可选，作废后同渠道同账期可重新对账")
public class ReconRemarkRequest {

    @Schema(description = "备注，最长 200 字", example = "渠道账单拉错了账期，重对", maxLength = 200)
    @Size(max = 200, message = "备注最多 200 字")
    private String remark;

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
