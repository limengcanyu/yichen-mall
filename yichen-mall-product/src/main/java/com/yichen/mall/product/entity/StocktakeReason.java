package com.yichen.mall.product.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 盘点差异原因字典（M64，对应表 pms_stocktake_reason）。
 *
 * <p>与 M28 售后原因的关键差异：<b>只存 code、不落名称快照</b>。归因是统计口径，
 * 字典改名必须立刻反映到历史统计（否则同一口径会拆成「旧名」「新名」两行）；
 * 字典只启停不删除，因此不会出现悬空 code。
 */
@TableName("pms_stocktake_reason")
public class StocktakeReason {

    /** 方向：盘盈（实盘 &gt; 账面） */
    public static final int DIRECTION_GAIN = 1;

    /** 方向：盘亏（实盘 &lt; 账面） */
    public static final int DIRECTION_LOSS = 2;

    /** 方向：两者通用 */
    public static final int DIRECTION_BOTH = 3;

    public static final int DISABLED = 0;
    public static final int ENABLED = 1;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    /** 原因编码：大写字母 / 数字 / 下划线，创建后不可改 */
    private String code;

    /** 原因名称，可改 */
    private String name;

    /** 适用方向：1 盘盈 2 盘亏 3 两者 */
    private Integer direction;

    /** 排序，越小越前 */
    private Integer sortNo;

    /** 1 启用 0 停用 */
    private Integer enabled;

    /** 备注 */
    private String remark;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** 该项是否适用于某个差异方向（{@code diff} 为「实盘 − 账面」）。 */
    public static boolean fits(int direction, int diff) {
        if (direction == DIRECTION_BOTH) {
            return diff != 0;
        }
        if (direction == DIRECTION_GAIN) {
            return diff > 0;
        }
        return direction == DIRECTION_LOSS && diff < 0;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Integer getDirection() {
        return direction;
    }

    public void setDirection(Integer direction) {
        this.direction = direction;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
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
}
