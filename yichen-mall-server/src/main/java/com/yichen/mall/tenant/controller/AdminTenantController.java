package com.yichen.mall.tenant.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.tenant.dto.TenantBootstrapResult;
import com.yichen.mall.tenant.dto.TenantCreateRequest;
import com.yichen.mall.tenant.dto.TenantStatusRequest;
import com.yichen.mall.tenant.dto.TenantUpdateRequest;
import com.yichen.mall.tenant.dto.TenantView;
import com.yichen.mall.tenant.service.TenantBootstrapService;
import com.yichen.mall.tenant.service.TenantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 多店铺管理（M39，仅平台超管）。
 *
 * <p>令牌角色为 ADMIN 只是第一道门；这里的每个方法还会校验令牌租户必须是 0 号（平台自营），
 * 其他店铺的管理员一律返回 403 {@code 仅平台超管可管理店铺}。
 */
@Tag(name = "管理端店铺", description = "多店铺（租户）管理：列表、新建、编辑、启停与初始化，仅平台超管可用")
@RestController
@RequestMapping("/api/admin/tenants")
public class AdminTenantController {

    private final TenantService tenantService;
    private final TenantBootstrapService tenantBootstrapService;

    public AdminTenantController(TenantService tenantService,
                                 TenantBootstrapService tenantBootstrapService) {
        this.tenantService = tenantService;
        this.tenantBootstrapService = tenantBootstrapService;
    }

    @Operation(summary = "店铺列表",
            description = "仅平台超管（令牌 tid=0）。keyword 同时模糊匹配编码与名称（≤32 字），status 只接受 0/1；"
                    + "按 id 升序，平台自营固定在第一行。initialized 以运费规则是否存在判定，expired 按到期时间现算。")
    @GetMapping
    public R<List<TenantView>> list(
            @Parameter(description = "关键词：同时匹配店铺编码与名称，最多 32 字", example = "plat")
            @RequestParam(required = false) String keyword,
            @Parameter(description = "状态：1 启用 0 停用，不传为全部", example = "1")
            @RequestParam(required = false) Integer status) {
        return R.ok(tenantService.list(keyword, status));
    }

    @Operation(summary = "新建店铺",
            description = "仅平台超管。编码统一转小写且全表唯一；同时按 adminUsername/adminPassword"
                    + "（缺省 admin / yichen123）在新店内建管理员账号——sys_user 的唯一键是 (username, tenant_id)，"
                    + "各店可同名。创建后立即启用但主数据为空，需再调 POST /{id}/bootstrap；返回新建后的店铺。")
    @PostMapping
    public R<TenantView> create(@Valid @RequestBody TenantCreateRequest request) {
        return R.ok(tenantService.create(request));
    }

    @Operation(summary = "编辑店铺资料",
            description = "仅平台超管。只改名称/联系人/电话/到期时间/备注；编码是登录凭据与数据归属标识，不可修改。"
                    + "到期时间只做展示与到期标记，不自动停用。")
    @PutMapping("/{id}")
    public R<TenantView> update(@Parameter(description = "店铺 ID") @PathVariable Long id,
                                @Valid @RequestBody TenantUpdateRequest request) {
        return R.ok(tenantService.update(id, request));
    }

    @Operation(summary = "启用 / 停用店铺",
            description = "仅平台超管。停用后该店新登录直接报「店铺不存在或已停用」；已签发的令牌不主动撤销，"
                    + "按 JWT 有效期（2 小时）自然过期——停用是「不再放新人与新单进来」，不是踢人下线。"
                    + "平台自营（id=0）不可停用；状态与现值相同视为幂等成功。")
    @PutMapping("/{id}/status")
    public R<TenantView> updateStatus(@Parameter(description = "店铺 ID") @PathVariable Long id,
                                      @RequestBody TenantStatusRequest request) {
        return R.ok(tenantService.updateStatus(id, request.getStatus()));
    }

    @Operation(summary = "初始化店铺主数据",
            description = "仅平台超管。幂等播种 7 类单店主数据：分类 3 条、运费规则 1 条、会员等级 4 档、"
                    + "签到规则 1 条、评价奖励规则 1 条、售后原因 10 条、满减活动 1 条（默认停用）。"
                    + "已存在的类别跳过并在 skipped 里返回；不播种商品、券、轮播图。")
    @PostMapping("/{id}/bootstrap")
    public R<TenantBootstrapResult> bootstrap(
            @Parameter(description = "店铺 ID") @PathVariable Long id) {
        return R.ok(tenantBootstrapService.bootstrap(id));
    }
}
