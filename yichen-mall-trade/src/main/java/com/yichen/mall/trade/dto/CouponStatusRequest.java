package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 优惠券上下架请求（M22）。
 */
@Schema(description = "优惠券上下架")
public class CouponStatusRequest {

    @Schema(description = "1 启用（可领可用）0 停用（不可领，已领的仍可用）", example = "1",
            allowableValues = {"0", "1"})
    private Integer status;

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }
}
