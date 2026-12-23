package com.yichen.mall.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * 编辑店铺请求（M39，仅平台超管）。
 *
 * <p>店铺编码是登录凭据与数据归属标识，创建后不允许修改，因此不在本请求里。
 */
@Schema(description = "编辑店铺请求")
public class TenantUpdateRequest {

    @Schema(description = "店铺名称，买家可见", example = "易宸优选店",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请填写店铺名称")
    @Size(max = 64, message = "店铺名称最多 64 字")
    private String name;

    @Schema(description = "联系人", example = "张三")
    @Size(max = 32, message = "联系人最多 32 字")
    private String contact;

    @Schema(description = "联系电话", example = "13800001111")
    @Size(max = 20, message = "联系电话最多 20 字")
    private String phone;

    @Schema(description = "到期时间（ISO 格式，空为长期；到期后自动停用）", example = "2027-12-31T23:59:59")
    private LocalDateTime expireAt;

    @Schema(description = "备注", example = "内测店铺")
    @Size(max = 255, message = "备注最多 255 字")
    private String remark;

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

    public LocalDateTime getExpireAt() {
        return expireAt;
    }

    public void setExpireAt(LocalDateTime expireAt) {
        this.expireAt = expireAt;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
