package com.yichen.mall.tenant.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantDirectory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 店铺信息（公开，M39）。
 *
 * <p>买家侧按店铺编码查店名，供 v2 多店铺入口使用；本轮 H5 不接，先留出稳定契约。
 */
@Tag(name = "买家-店铺信息", description = "按店铺编码查店铺名（公开）")
@RestController
@RequestMapping("/api/mall/tenant")
public class MallTenantController {

    private final TenantDirectory tenantDirectory;

    public MallTenantController(TenantDirectory tenantDirectory) {
        this.tenantDirectory = tenantDirectory;
    }

    @Operation(summary = "按编码查店铺",
            description = "公开接口，无需登录。code 不区分大小写，不传按平台自营 plat 处理；"
                    + "店铺不存在或已停用返回 400「店铺不存在或已停用」，与登录口径一致。")
    @GetMapping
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
