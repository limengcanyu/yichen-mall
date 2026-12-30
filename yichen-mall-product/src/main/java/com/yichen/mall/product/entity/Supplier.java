package com.yichen.mall.product.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 供应商主数据（M57，对应表 {@code pms_supplier}）。
 *
 * <p>供应商是主数据：补货单生成时把<b>当时的名称</b>快照进
 * {@code pms_replenish_order.supplier_name}，后续改名不回刷历史单。
 * 只提供启停、不提供删除——删行会让历史补货单出现空引用（同 M28 售后原因的做法）。
 */
@TableName("pms_supplier")
public class Supplier {

    public static final int DISABLED = 0;
    public static final int ENABLED = 1;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    /** 供应商编码：手填（大写字母/数字/下划线/中划线）或 SUP{id:04d} 自动生成；创建后不可改 */
    private String code;

    /** 供应商名称，同店唯一 */
    private String name;

    private String contact;

    private String phone;

    private String address;

    /** 1 启用 0 停用 */
    private Integer status;

    /** 账期天数（M71）：0 现结、1~365 天；只影响之后新增的到货单，历史到货单按到货时快照 */
    private Integer paymentDays;

    /** 见票付款（M79）：1=付款登记只能冲销已被有效采购发票覆盖的金额；0=老规则（只校验应付 − 已付） */
    private Integer payRequiresInvoice;

    private String remark;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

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

    public String getContact() {
        return contact;
    }

    public void setContact(String contact) {
        this.contact = contact;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Integer getPaymentDays() {
        return paymentDays;
    }

    public void setPaymentDays(Integer paymentDays) {
        this.paymentDays = paymentDays;
    }

    public Integer getPayRequiresInvoice() {
        return payRequiresInvoice;
    }

    public void setPayRequiresInvoice(Integer payRequiresInvoice) {
        this.payRequiresInvoice = payRequiresInvoice;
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
