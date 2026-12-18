package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 买家填写退货物流的请求体。
 */
@Schema(description = "退货物流")
public class RefundReturnRequest {

    @Schema(description = "物流公司", example = "顺丰速运", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请填写物流公司")
    @Size(max = 64, message = "物流公司名称过长")
    private String company;

    @Schema(description = "运单号", example = "SF1234567890", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请填写运单号")
    @Size(max = 64, message = "运单号过长")
    private String trackingNo;

    public String getCompany() {
        return company;
    }

    public void setCompany(String company) {
        this.company = company;
    }

    public String getTrackingNo() {
        return trackingNo;
    }

    public void setTrackingNo(String trackingNo) {
        this.trackingNo = trackingNo;
    }
}
