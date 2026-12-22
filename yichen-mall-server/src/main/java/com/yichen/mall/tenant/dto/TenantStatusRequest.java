package com.yichen.mall.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 店铺启停请求（M39）。
 */
@Schema(description = "店铺启停")
public class TenantStatusRequest {

    @Schema(description = "1 启用 0 停用；平台自营不可停用", example = "1", allowableValues = {"0", "1"})
    private Integer status;

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }
}
