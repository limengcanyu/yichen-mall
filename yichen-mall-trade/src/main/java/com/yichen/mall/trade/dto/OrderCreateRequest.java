package com.yichen.mall.trade.dto;

import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/**
 * 下单请求：基于购物车中勾选的 SKU。
 */
public class OrderCreateRequest {

    @NotEmpty(message = "请选择要结算的商品")
    private List<Long> skuIds;

    private String remark;

    public List<Long> getSkuIds() {
        return skuIds;
    }

    public void setSkuIds(List<Long> skuIds) {
        this.skuIds = skuIds;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
