package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 补货单明细（M55，快照语义）。生成后参数、可售、日均、建议量全部冻结。
 */
@TableName("pms_replenish_order_item")
public class ReplenishOrderItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 补货单 ID */
    private Long orderId;

    /** SKU ID */
    private Long skuId;

    /** SKU 编码（快照） */
    private String skuNo;

    /** SKU 名称（快照） */
    private String skuName;

    /** 商品名称（快照） */
    private String spuName;

    /** 生成时可售 = stock - locked_stock（快照） */
    private Integer availableStock;

    /** 日均销量（快照） */
    private BigDecimal dailySales;

    /** 覆盖天数（快照） */
    private Integer coverDays;

    /** 安全库存（快照） */
    private Integer safetyStock;

    /** 起订量（快照） */
    private Integer minOrderQty;

    /** 建议补货量（已按起订量取整，快照） */
    private Integer suggestQty;

    /** 生成时快照的成本价（M61，可空 = SKU 未维护成本价；之后改 SKU 价不回刷） */
    private BigDecimal costPrice;

    /** 该行累计已到件数（M56），恒 <= suggestQty；含拒收件数 */
    private Integer arrivedQty;

    /** 该行累计入库件数（M58，= 合格 + 让步），恒 <= arrivedQty */
    private Integer receivedQty;

    /** 该行累计拒收件数（M58，不入库），恒满足 arrivedQty = receivedQty + rejectedQty */
    private Integer rejectedQty;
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

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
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

    public Integer getAvailableStock() {
        return availableStock;
    }

    public void setAvailableStock(Integer availableStock) {
        this.availableStock = availableStock;
    }

    public BigDecimal getDailySales() {
        return dailySales;
    }

    public void setDailySales(BigDecimal dailySales) {
        this.dailySales = dailySales;
    }

    public Integer getCoverDays() {
        return coverDays;
    }

    public void setCoverDays(Integer coverDays) {
        this.coverDays = coverDays;
    }

    public Integer getSafetyStock() {
        return safetyStock;
    }

    public void setSafetyStock(Integer safetyStock) {
        this.safetyStock = safetyStock;
    }

    public Integer getMinOrderQty() {
        return minOrderQty;
    }

    public void setMinOrderQty(Integer minOrderQty) {
        this.minOrderQty = minOrderQty;
    }

    public Integer getSuggestQty() {
        return suggestQty;
    }

    public void setSuggestQty(Integer suggestQty) {
        this.suggestQty = suggestQty;
    }

    public BigDecimal getCostPrice() {
        return costPrice;
    }

    public void setCostPrice(BigDecimal costPrice) {
        this.costPrice = costPrice;
    }

    public Integer getArrivedQty() {
        return arrivedQty;
    }

    public void setArrivedQty(Integer arrivedQty) {
        this.arrivedQty = arrivedQty;
    }

    public Integer getReceivedQty() {
        return receivedQty;
    }

    public void setReceivedQty(Integer receivedQty) {
        this.receivedQty = receivedQty;
    }

    public Integer getRejectedQty() {
        return rejectedQty;
    }

    public void setRejectedQty(Integer rejectedQty) {
        this.rejectedQty = rejectedQty;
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
