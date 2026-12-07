package com.yichen.mall.product.dto;

import jakarta.validation.constraints.NotNull;

/**
 * SPU 上/下架请求。
 */
public class SpuStatusRequest {

    /** 1 上架 0 下架 */
    @NotNull(message = "状态不能为空")
    private Integer status;

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }
}
