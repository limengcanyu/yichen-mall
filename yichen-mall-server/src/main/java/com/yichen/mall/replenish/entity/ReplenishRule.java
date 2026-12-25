package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * SKU 补货参数（M55）。一 SKU 一条，由 {@code ReplenishService} 现查保证，不建带 deleted 的唯一键。
 */
@TableName("pms_replenish_rule")
public class ReplenishRule {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** SKU ID */
    private Long skuId;

    /** 安全库存（>=0） */
    private Integer safetyStock;

    /** 补货覆盖天数（1~90） */
    private Integer coverDays;

    /** 起订量（1~9999），建议量按它向上取整 */
    private Integer minOrderQty;

    /** 1 启用 0 停用 */
    private Integer enabled;

    /** 到货是否需质检（M58）：1 需检（到货必须填合格/让步/拒收） 0 免检（全部视为合格） */
    private Integer inspectRequired;

    /** 备注 */
    private String remark;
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

    public Long getSkuId() {
        return skuId;
    }

    public void setSkuId(Long skuId) {
        this.skuId = skuId;
    }

    public Integer getSafetyStock() {
        return safetyStock;
    }

    public void setSafetyStock(Integer safetyStock) {
        this.safetyStock = safetyStock;
    }

    public Integer getCoverDays() {
        return coverDays;
    }

    public void setCoverDays(Integer coverDays) {
        this.coverDays = coverDays;
    }

    public Integer getMinOrderQty() {
        return minOrderQty;
    }

    public void setMinOrderQty(Integer minOrderQty) {
        this.minOrderQty = minOrderQty;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }

    public Integer getInspectRequired() {
        return inspectRequired;
    }

    public void setInspectRequired(Integer inspectRequired) {
        this.inspectRequired = inspectRequired;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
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
