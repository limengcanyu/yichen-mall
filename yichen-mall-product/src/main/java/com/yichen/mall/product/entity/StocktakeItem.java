package com.yichen.mall.product.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 库存盘点明细（M62，快照语义）。
 *
 * <p>{@code book_qty} 是<b>生成盘点单时的账面快照</b>，之后 SKU 库存怎么变都不回刷它；
 * {@code counted_qty} 为 {@code null} 表示「这一行还没盘」。
 * <b>差异不落列</b>，一律 {@code counted_qty - book_qty} 现算。
 */
@TableName("pms_stocktake_item")
public class StocktakeItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 盘点单 ID */
    private Long stocktakeId;

    /** SKU ID */
    private Long skuId;

    /** SKU 编码（快照） */
    private String skuNo;

    /** SKU 名称（快照） */
    private String skuName;

    /** 商品名称（快照） */
    private String spuName;

    /** 账面快照 = 生成时的 pms_sku.stock（不含锁定库存） */
    private Integer bookQty;

    /** 实盘件数，null = 未盘 */
    private Integer countedQty;

    /** 差异原因（自由备注） */
    private String reason;

    /** 差异原因编码（M64 归类键，null = 未归因；只存 code，展示时现查字典） */
    private String reasonCode;

    private Long tenantId;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @TableLogic
    private Integer deleted;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getStocktakeId() {
        return stocktakeId;
    }

    public void setStocktakeId(Long stocktakeId) {
        this.stocktakeId = stocktakeId;
    }

    public Long getSkuId() {
        return skuId;
    }

    public void setSkuId(Long skuId) {
        this.skuId = skuId;
    }

    public String getSkuNo() {
        return skuNo;
    }

    public void setSkuNo(String skuNo) {
        this.skuNo = skuNo;
    }

    public String getSkuName() {
        return skuName;
    }

    public void setSkuName(String skuName) {
        this.skuName = skuName;
    }

    public String getSpuName() {
        return spuName;
    }

    public void setSpuName(String spuName) {
        this.spuName = spuName;
    }

    public Integer getBookQty() {
        return bookQty;
    }

    public void setBookQty(Integer bookQty) {
        this.bookQty = bookQty;
    }

    public Integer getCountedQty() {
        return countedQty;
    }

    public void setCountedQty(Integer countedQty) {
        this.countedQty = countedQty;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public String getReasonCode() {
        return reasonCode;
    }

    public void setReasonCode(String reasonCode) {
        this.reasonCode = reasonCode;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }
}
