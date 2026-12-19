package com.yichen.mall.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 退款单明细（对应表 oms_refund_item）。
 *
 * <p>一张退款单对多条订单明细：一行一个 SKU + 本次退款数量 + 单价快照。
 * 明细行写入后不再修改——改数量只会发生在申请阶段，申请失败整单事务回滚。
 */
@TableName("oms_refund_item")
public class RefundItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long refundId;

    private Long orderItemId;

    private Long skuId;

    private Long spuId;

    /** 下单时 SKU 名称快照 */
    private String skuName;

    /** 成交单价快照 */
    private BigDecimal skuPrice;

    /** 本次退款数量 */
    private Integer quantity;

    /** 本行退款金额 = 单价 × 数量 */
    private BigDecimal amount;

    /** 换货目标 SKU；为空表示原样换（同 SKU） */
    private Long exchangeSkuId;

    /** 换货目标 SKU 名称快照 */
    private String exchangeSkuName;

    /** 换货目标 SKU 价格快照（申请时校验与成交价相等，为后续差价能力留位） */
    private BigDecimal exchangeSkuPrice;

    private Long tenantId;

    private LocalDateTime createdAt;

    @TableLogic
    private Integer deleted;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getRefundId() {
        return refundId;
    }

    public void setRefundId(Long refundId) {
        this.refundId = refundId;
    }

    public Long getOrderItemId() {
        return orderItemId;
    }

    public void setOrderItemId(Long orderItemId) {
        this.orderItemId = orderItemId;
    }

    public Long getSkuId() {
        return skuId;
    }

    public void setSkuId(Long skuId) {
        this.skuId = skuId;
    }

    public Long getSpuId() {
        return spuId;
    }

    public void setSpuId(Long spuId) {
        this.spuId = spuId;
    }

    public String getSkuName() {
        return skuName;
    }

    public void setSkuName(String skuName) {
        this.skuName = skuName;
    }

    public BigDecimal getSkuPrice() {
        return skuPrice;
    }

    public void setSkuPrice(BigDecimal skuPrice) {
        this.skuPrice = skuPrice;
    }

    public Integer getQuantity() {
        return quantity;
    }

    public void setQuantity(Integer quantity) {
        this.quantity = quantity;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public Long getExchangeSkuId() {
        return exchangeSkuId;
    }

    public void setExchangeSkuId(Long exchangeSkuId) {
        this.exchangeSkuId = exchangeSkuId;
    }

    public String getExchangeSkuName() {
        return exchangeSkuName;
    }

    public void setExchangeSkuName(String exchangeSkuName) {
        this.exchangeSkuName = exchangeSkuName;
    }

    public BigDecimal getExchangeSkuPrice() {
        return exchangeSkuPrice;
    }

    public void setExchangeSkuPrice(BigDecimal exchangeSkuPrice) {
        this.exchangeSkuPrice = exchangeSkuPrice;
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

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }
}
