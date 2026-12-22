package com.yichen.mall.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * 新建店铺请求（M39，仅平台超管）。
 *
 * <p>店铺编码用于登录（{@code tenantCode}），全表唯一且统一小写；创建后处于启用状态，
 * 但主数据为空，需要再调一次 bootstrap 初始化。
 */
@Schema(description = "新建店铺请求")
public class TenantCreateRequest {

    @Schema(description = "店铺编码：登录时使用，2~32 位字母/数字/下划线/连字符，保存时转小写",
            example = "shop02", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请填写店铺编码")
    @Pattern(regexp = "^[A-Za-z0-9_-]{2,32}$", message = "店铺编码只能包含字母、数字、下划线与连字符，2~32 位")
    private String code;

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

    @Schema(description = "到期时间，空为长期", example = "2027-12-31 23:59:59")
    private LocalDateTime expireAt;

    @Schema(description = "备注", example = "内测店铺")
    @Size(max = 255, message = "备注最多 255 字")
    private String remark;

    @Schema(description = "店铺管理员账号，缺省 admin；账号在店铺内唯一（不同店铺可同名）",
            example = "admin")
    @Size(max = 32, message = "管理员账号最多 32 字")
    private String adminUsername;

    @Schema(description = "管理员初始密码，缺省 yichen123；建议首次登录后立即修改", example = "yichen123")
    @Size(min = 6, max = 32, message = "管理员密码需 6~32 位")
    private String adminPassword;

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

    public String getAdminUsername() {
        return adminUsername;
    }

    public void setAdminUsername(String adminUsername) {
        this.adminUsername = adminUsername;
    }

    public String getAdminPassword() {
        return adminPassword;
    }

    public void setAdminPassword(String adminPassword) {
        this.adminPassword = adminPassword;
    }
}
