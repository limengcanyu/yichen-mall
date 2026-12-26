package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

/**
 * 编辑商品（SPU + SKU diff）请求。
 *
 * <p>SKU 以 {@code id} 为锚：带 id 为更新，不带 id 为新增，请求中缺失的旧 SKU 视为删除。
 * 已存在 SKU 的 {@code stock} 在此接口内被忽略，库存只能通过调库存接口修改，
 * 避免编辑表单里的旧库存覆盖期间的下单/取消变动。
 */
public class SpuUpdateRequest {

    @NotBlank(message = "商品名称不能为空")
    private String name;

    @NotNull(message = "分类ID不能为空")
    private Long categoryId;

    @Size(max = 120, message = "副标题过长")
    private String subTitle;

    @Size(max = 255, message = "主图地址过长")
    private String mainImage;

    /**
     * 商品相册（M49）：**整组覆盖**——传了就以此为准，不传保持原状，传空数组才清空。
     * 最多 9 张，顺序即展示顺序；地址与重复校验在服务层统一做。
     */
    @Schema(description = "商品相册（≤9 张，顺序即轮播顺序，第一张当封面）；整组覆盖：不传不动、[] 清空",
            example = "[\"/goods/phone-x5.svg\", \"/goods/phone-x5-silver.svg\"]")
    @Size(max = 9, message = "商品相册最多 9 张")
    private List<String> images;

    /** 详情图（M49）：整组覆盖语义同上，最多 20 张。 */
    @Schema(description = "详情图（≤20 张长图，竖排展示在价格区下方）；整组覆盖：不传不动、[] 清空",
            example = "[\"/goods/phone-x5-detail-1.svg\"]")
    @Size(max = 20, message = "详情图最多 20 张")
    private List<String> detailImages;

    @Valid
    @NotEmpty(message = "至少需要一个 SKU")
    @Size(max = 50, message = "单个商品最多 50 个 SKU")
    private List<SkuItem> skus;

    public static class SkuItem {

        /** 为空表示新增 SKU */
        private Long id;

        /** 规格编码：仅新增 SKU 生效（已有 SKU 不可改码），留空自动生成 */
        private String skuNo;

        @NotBlank(message = "SKU 名称不能为空")
        private String name;

        @NotNull(message = "SKU 价格不能为空")
        @DecimalMin(value = "0.01", message = "SKU 价格必须大于 0")
        private BigDecimal price;

        /** 仅新增 SKU 生效；已有 SKU 请走调库存接口 */
        @Min(value = 0, message = "SKU 库存不能为负数")
        private Integer stock;

        /** 仅新增时决定初始状态，已有 SKU 可传 0 停用 / 1 启用 */
        @Min(value = 0, message = "SKU 状态非法")
        @Max(value = 1, message = "SKU 状态非法")
        private Integer status;

        /** 主供应商 ID（M57）：null/缺省 = 不动，0 = 清空，正数 = 设为该供应商 */
        @Min(value = 0, message = "供应商 ID 非法")
        private Long supplierId;

        /** 采购成本价（M61）：null/缺省 = 不动，0 = 清空（未维护），正数 = 设置 */
        private BigDecimal costPrice;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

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

        public Integer getStatus() {
            return status;
        }

        public void setStatus(Integer status) {
            this.status = status;
        }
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
