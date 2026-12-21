package com.yichen.mall.product.dto;

import java.math.BigDecimal;

/**
 * 批量取 SPU 最低 SKU 价的行（M24 收藏/足迹列表用，口径与 SpuService.MIN_PRICE_SQL 一致）。
 */
public class SpuMinPrice {

    private Long spuId;

    private BigDecimal minPrice;

    public Long getSpuId() {
        return spuId;
    }

    public void setSpuId(Long spuId) {
        this.spuId = spuId;
    }

    public BigDecimal getMinPrice() {
        return minPrice;
    }

    public void setMinPrice(BigDecimal minPrice) {
        this.minPrice = minPrice;
    }
}
