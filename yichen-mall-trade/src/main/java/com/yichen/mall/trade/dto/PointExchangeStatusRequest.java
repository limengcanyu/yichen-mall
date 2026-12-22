package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 积分兑换配置启停请求（M35）。
 */
@Schema(description = "积分兑换配置启停")
public class PointExchangeStatusRequest {

    @Schema(description = "1 启用 0 停用；停用后列表不展示、也不能兑换", example = "1",
            allowableValues = {"0", "1"})
    private Integer enabled;

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }
}
