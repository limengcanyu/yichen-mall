package com.yichen.mall.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 售后原因字典（M28，对应表 oms_refund_reason）。
 *
 * <p>字典是主数据：买家申请时按 {@code code} 选择，服务端把<b>当时的名称</b>快照进
 * {@code oms_refund.reason}；字典后续改名不回刷历史单据。
 */
@TableName("oms_refund_reason")
public class RefundReason {

    /** 适用类型位：仅退款 */
    public static final int SCOPE_ONLY_REFUND = 1;
    /** 适用类型位：退货退款 */
    public static final int SCOPE_RETURN_REFUND = 2;
    /** 适用类型位：换货 */
    public static final int SCOPE_EXCHANGE = 4;
    /** 三种类型都适用 */
    public static final int SCOPE_ALL = SCOPE_ONLY_REFUND | SCOPE_RETURN_REFUND | SCOPE_EXCHANGE;

    public static final int DISABLED = 0;
    public static final int ENABLED = 1;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    /** 原因编码，大写字母 / 数字 / 下划线 */
    private String code;

    /** 原因名称，买家可见 */
    private String name;

    /** 适用售后类型位掩码：1 仅退款 2 退货退款 4 换货 */
    private Integer typeScope;

    /** 排序，越小越前 */
    private Integer sortNo;

    /** 1 启用 0 停用 */
    private Integer enabled;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** 位掩码是否适用于给定售后类型（type 取 1/2/3）。 */
    public static boolean fits(int typeScope, int type) {
        int bit = switch (type) {
            case 2 -> SCOPE_RETURN_REFUND;
            case 3 -> SCOPE_EXCHANGE;
            default -> SCOPE_ONLY_REFUND;
        };
        return (typeScope & bit) != 0;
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

    public Integer getTypeScope() {
        return typeScope;
    }

    public void setTypeScope(Integer typeScope) {
        this.typeScope = typeScope;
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
