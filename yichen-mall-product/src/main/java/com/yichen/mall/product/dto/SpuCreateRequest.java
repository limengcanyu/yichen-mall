package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;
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

    /**
     * 商品相册（详情页顶部轮播，M49）：最多 9 张，顺序即展示顺序。
     * 地址校验（http(s):// 或 / 开头、不重复）在服务层统一做。
     */
    @Schema(description = "商品相册（≤9 张，顺序即轮播顺序，第一张当封面）；整组覆盖：不传不动、[] 清空",
            example = "[\"/goods/phone-x5.svg\", \"/goods/phone-x5-silver.svg\"]")
    @Size(max = 9, message = "商品相册最多 9 张")
    private List<String> images;

    /** 详情图（价格区下方长图竖排，M49）：最多 20 张，顺序即展示顺序。 */
    @Schema(description = "详情图（≤20 张长图，竖排展示在价格区下方）；整组覆盖：不传不动、[] 清空",
            example = "[\"/goods/phone-x5-detail-1.svg\"]")
    @Size(max = 20, message = "详情图最多 20 张")
    private List<String> detailImages;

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

        /** 主供应商 ID（M57，可空）：0 与 null 都按「未指定供应商」处理，非 0 必须是存在的供应商 */
        private Long supplierId;

        /** 采购成本价（M61，可空）：空 = 未维护（不是 0）；最多两位小数、上限 99999999.99 */
        private BigDecimal costPrice;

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

        public Long getSupplierId() {
            return supplierId;
        }

        public void setSupplierId(Long supplierId) {
            this.supplierId = supplierId;
        }

        public BigDecimal getCostPrice() {
            return costPrice;
        }

        public void setCostPrice(BigDecimal costPrice) {
            this.costPrice = costPrice;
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

    public List<String> getImages() {
        return images;
    }

    public void setImages(List<String> images) {
        this.images = images;
    }

    public List<String> getDetailImages() {
        return detailImages;
    }

    public void setDetailImages(List<String> detailImages) {
        this.detailImages = detailImages;
    }
}
