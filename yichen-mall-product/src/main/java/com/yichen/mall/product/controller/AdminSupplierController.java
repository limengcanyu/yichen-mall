package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.product.dto.SupplierRequest;
import com.yichen.mall.product.service.SupplierService;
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

import java.util.Map;

/**
 * 管理端供应商主数据（M57）：查询、新增、编辑、启停；不提供删除。
 */
@RestController
@RequestMapping("/api/admin/suppliers")
@Tag(name = "管理端-供应商", description = "供应商主数据的查询、新增、编辑与启停（仅 ADMIN；只启停不删除）")
public class AdminSupplierController {

    private final SupplierService supplierService;

    public AdminSupplierController(SupplierService supplierService) {
        this.supplierService = supplierService;
    }

    @GetMapping
    @Operation(summary = "供应商列表",
            description = "分页返回，每行带 skuCount（该供应商关联的 SKU 数）。keyword 同时匹配编码、名称与联系人；"
                    + "status 传 0/1 过滤；pageSize 上限 100。")
    public R<PageResult<Map<String, Object>>> page(
            @Parameter(description = "关键词：编码 / 名称 / 联系人", example = "华东")
            @RequestParam(required = false) String keyword,
            @Parameter(description = "启用状态：1 启用 0 停用，空为全部") @RequestParam(required = false) Integer status,
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，上限 100") @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(supplierService.page(keyword, status, pageNo, pageSize));
    }

    @PostMapping
    @Operation(summary = "新增供应商",
            description = "code 留空按 id 自动生成 SUP0001；手填需 2~32 位字母/数字/下划线/中划线、转大写、"
                    + "不得占用 SUP+数字 自动号段。名称与编码同店唯一，新增项默认启用。")
    public R<Map<String, Object>> create(@Valid @RequestBody SupplierRequest.Create request) {
        return R.ok(supplierService.create(request));
    }

    @PutMapping("/{id}")
    @Operation(summary = "编辑供应商",
            description = "编码创建后不可改；名称仍要求同店唯一。历史补货单的 supplier_name 是生成当时的快照，不会随改名回刷。")
    public R<Map<String, Object>> update(
            @Parameter(description = "供应商 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody SupplierRequest.Update request) {
        return R.ok(supplierService.update(id, request));
    }

    @PutMapping("/{id}/status")
    @Operation(summary = "启停供应商",
            description = "停用只是标记，不解除 SKU 关联、不阻断补货生成（预览会给 supplierInactive 提示）。")
    public R<Void> updateStatus(
            @Parameter(description = "供应商 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody SupplierRequest.Status request) {
        supplierService.updateStatus(id, request.enabled());
        return R.ok();
    }
}
