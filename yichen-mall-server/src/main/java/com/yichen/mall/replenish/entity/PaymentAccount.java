package com.yichen.mall.replenish.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 付款账户（M72，对应表 {@code pms_payment_account}）。
 *
 * <p><b>余额不落列</b>：{@code balance = opening_balance − Σ(该账户 status=0 的付款金额)}，
 * 由 {@code PaymentAccountService.balanceOf} 现算（撤销付款自动回加，无需反向流水）。
 */
@TableName("pms_payment_account")
public class PaymentAccount {

    public static final int STATUS_ENABLED = 1;
    public static final int STATUS_DISABLED = 2;

    public static final int TYPE_BANK = 1;
    public static final int TYPE_CASH = 2;
    public static final int TYPE_THIRD = 3;

    /** 账户编码前缀：{@code AC + 4 位自增}。 */
    public static final String CODE_PREFIX = "AC";

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 账户编码：AC+4 位自增，先插后回写；创建后不可改 */
    private String code;

    /** 账户名称（同租户内唯一，Service 现查） */
    private String name;

    /** 1 银行 2 现金 3 第三方 */
    private Integer type;

    /** 开户行（type=1 填） */
    private String bankName;

    /** 账号/卡号：明文存，接口只回末四位 */
    private String accountNo;

    /** 绑定收款渠道（M73）：mock/wechat/alipay，空 = 不接收回款；同租户一渠道最多一个账户 */
    private String channelCode;

    /** 期初余额 */
    private BigDecimal openingBalance;

    /** 期初日期（流水区间默认左界，可空） */
    private LocalDate openingDate;

    /** 1 启用 2 停用 */
    private Integer status;

    private Integer sortNo;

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

    public Integer getType() {
        return type;
    }

    public void setType(Integer type) {
        this.type = type;
    }

    public String getBankName() {
        return bankName;
    }

    public void setBankName(String bankName) {
        this.bankName = bankName;
    }

    public String getAccountNo() {
        return accountNo;
    }

    public void setAccountNo(String accountNo) {
        this.accountNo = accountNo;
    }

    public String getChannelCode() {
        return channelCode;
    }

    public void setChannelCode(String channelCode) {
        this.channelCode = channelCode;
    }

    public BigDecimal getOpeningBalance() {
        return openingBalance;
    }

    public void setOpeningBalance(BigDecimal openingBalance) {
        this.openingBalance = openingBalance;
    }

    public LocalDate getOpeningDate() {
        return openingDate;
    }

    public void setOpeningDate(LocalDate openingDate) {
        this.openingDate = openingDate;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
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
