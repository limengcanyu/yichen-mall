package com.yichen.mall.tenant.dto;

import com.yichen.mall.system.entity.SysTenant;
import com.yichen.mall.tenant.support.TenantExpiry;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 店铺视图（管理端列表项）。
 *
 * <p>{@code platform} 标记平台自营（{@code id = 0}，不可停用）；
 * {@code initialized} 表示已有店铺级主数据（以运费规则是否存在判定）；{@code expired} 按到期时间现算。
 */
@Schema(description = "店铺视图")
public class TenantView {

    @Schema(description = "店铺 ID，平台自营为 0", example = "0")
    private Long id;

    @Schema(description = "店铺编码（登录用）", example = "plat")
    private String code;

    @Schema(description = "店铺名称", example = "易宸商城（平台自营）")
    private String name;

    @Schema(description = "联系人", example = "张三")
    private String contact;

    @Schema(description = "联系电话", example = "13800001111")
    private String phone;

    @Schema(description = "状态：1 启用 0 停用", example = "1")
    private Integer status;

    @Schema(description = "到期时间，空为长期", example = "2027-12-31 23:59:59")
    private LocalDateTime expireAt;

    @Schema(description = "备注", example = "默认租户，存量数据全部归属")
    private String remark;

    @Schema(description = "创建时间", example = "2026-12-23 10:00:00")
    private LocalDateTime createdAt;

    @Schema(description = "是否平台自营（不可停用）", example = "true")
    private boolean platform;

    @Schema(description = "是否已初始化单店主数据（运费规则/会员等级/售后原因等）", example = "true")
    private boolean initialized;

    @Schema(description = "是否已过到期时间", example = "false")
    private boolean expired;

    @Schema(description = "距到期剩余天数：长期为 null，已到期为 0，其余向上取整到天", example = "12")
    private Integer expireDaysLeft;

    @Schema(description = "是否即将到期（未过期且剩余天数不超过提醒阈值）", example = "false")
    private boolean expiringSoon;

    /**
     * @param expiringDays 临期提醒阈值（天），{@code <= 0} 表示关闭提醒
     */
    public static TenantView of(SysTenant tenant, boolean initialized, LocalDateTime now,
                                int expiringDays) {
        TenantView view = new TenantView();
        view.id = tenant.getId();
        view.code = tenant.getCode();
        view.name = tenant.getName();
        view.contact = tenant.getContact();
        view.phone = tenant.getPhone();
        view.status = tenant.getStatus();
        view.expireAt = tenant.getExpireAt();
        view.remark = tenant.getRemark();
        view.createdAt = tenant.getCreatedAt();
        view.platform = tenant.getId() != null && tenant.getId() == 0L;
        view.initialized = initialized;
        view.expired = TenantExpiry.expired(tenant.getExpireAt(), now);
        view.expireDaysLeft = TenantExpiry.daysLeft(tenant.getExpireAt(), now);
        view.expiringSoon = TenantExpiry.expiringSoon(tenant.getExpireAt(), now, expiringDays);
        return view;
    }

    public Long getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public String getContact() {
        return contact;
    }

    public String getPhone() {
        return phone;
    }

    public Integer getStatus() {
        return status;
    }

    public LocalDateTime getExpireAt() {
        return expireAt;
    }

    public String getRemark() {
        return remark;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public boolean isPlatform() {
        return platform;
    }

    public boolean isInitialized() {
        return initialized;
    }

    public boolean isExpired() {
        return expired;
    }

    public Integer getExpireDaysLeft() {
        return expireDaysLeft;
    }

    public boolean isExpiringSoon() {
        return expiringSoon;
    }
}
