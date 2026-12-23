package com.yichen.mall.tenant.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.framework.tenant.TenantDirectory;
import com.yichen.mall.tenant.dto.ShopOptionView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 店铺信息（公开，M39 / M40）。
 *
 * <p>买家侧选店用：{@code /tenants} 给选店弹层列启用店铺，{@code /tenant} 按编码查单个店名。
 * 只暴露选店必须的 {@code code/name/platform}，不含联系人与到期时间。
 */
@Tag(name = "买家-店铺信息", description = "启用店铺列表与按编码查店铺名（公开）")
@RestController
@RequestMapping("/api/mall")
public class MallTenantController {

    private final TenantDirectory tenantDirectory;

    public MallTenantController(TenantDirectory tenantDirectory) {
        this.tenantDirectory = tenantDirectory;
    }

    @Operation(summary = "启用店铺列表",
            description = "公开接口，无需登录。只返回启用中的店铺，按 id 升序（平台自营天然第一），"
                    + "字段仅 code / name / platform，供买家侧选店弹层使用。")
    @GetMapping("/tenants")
    public R<List<ShopOptionView>> list() {
        return R.ok(tenantDirectory.enabledShops().stream()
                .map(shop -> new ShopOptionView(shop.code(), shop.name(),
                        shop.id() == TenantContext.DEFAULT_TENANT_ID))
                .toList());
    }

    @Operation(summary = "按编码查店铺",
            description = "公开接口，无需登录。code 不区分大小写，不传按平台自营 plat 处理；"
                    + "店铺不存在或已停用返回 400「店铺不存在或已停用」，与登录口径一致。")
    @GetMapping("/tenant")
    public R<TenantDirectory.TenantInfo> detail(
            @Parameter(description = "店铺编码，如 plat / shop02", example = "plat")
            @RequestParam(required = false) String code) {
        TenantDirectory.TenantInfo tenant = tenantDirectory.findByCode(code)
                .orElseThrow(() -> new BizException(ResultCode.NOT_FOUND.getCode(), "店铺不存在或已停用"));
        if (tenant.status() != 1) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "店铺不存在或已停用");
        }
        return R.ok(tenant);
    }
}
