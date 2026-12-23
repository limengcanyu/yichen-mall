package com.yichen.mall.product.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

/**
 * 创建商品（SPU + SKU）请求。
 */
public class SpuCreateRequest {

    /**
     * 商品编码：可留空（插入后按 id 自动生成 SP000100）；手填需唯一且不得占用自动号段。
     */
    private String spuNo;

    @NotBlank(message = "商品名称不能为空")
    private String name;

    @NotNull(message = "分类ID不能为空")
    private Long categoryId;

    private String subTitle;

    private String mainImage;

    @Valid
    @NotEmpty(message = "至少需要一个 SKU")
    @Size(max = 50, message = "单个商品最多 50 个 SKU")
    private List<SkuItem> skus;

    public static class SkuItem {

        /** 规格编码：可留空（自动生成 spuNo-0001）；手填必须以商品编码为前缀 */
        private String skuNo;

        @NotBlank(message = "SKU 名称不能为空")
        private String name;

        @NotNull(message = "SKU 价格不能为空")
        @DecimalMin(value = "0.01", message = "SKU 价格必须大于 0")
        private BigDecimal price;

        @NotNull(message = "SKU 库存不能为空")
        @Min(value = 0, message = "SKU 库存不能为负数")
        private Integer stock;

        public String getSkuNo() {
            return skuNo;
        }

        public void setSkuNo(String skuNo) {
            this.skuNo = skuNo;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public BigDecimal getPrice() {
            return price;
        }

        public void setPrice(BigDecimal price) {
            this.price = price;
        }

        public Integer getStock() {
            return stock;
        }

        public void setStock(Integer stock) {
            this.stock = stock;
        }
    }

    public String getSpuNo() {
        return spuNo;
    }

    public void setSpuNo(String spuNo) {
        this.spuNo = spuNo;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Long getCategoryId() {
        return categoryId;
    }

    public void setCategoryId(Long categoryId) {
        this.categoryId = categoryId;
    }

    public String getSubTitle() {
        return subTitle;
    }

    public void setSubTitle(String subTitle) {
        this.subTitle = subTitle;
    }

    public String getMainImage() {
        return mainImage;
    }

    public void setMainImage(String mainImage) {
        this.mainImage = mainImage;
    }

    public List<SkuItem> getSkus() {
        return skus;
    }

    public void setSkus(List<SkuItem> skus) {
        this.skus = skus;
    }
}
