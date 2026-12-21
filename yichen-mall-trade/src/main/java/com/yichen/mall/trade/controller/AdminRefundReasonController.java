package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.trade.dto.RefundReasonRequest;
import com.yichen.mall.trade.dto.RefundReasonStatusRequest;
import com.yichen.mall.trade.service.RefundReasonService;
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
import java.util.Map;

/**
 * 管理端售后原因字典（M28）：新增、编辑、启停；不提供删除。
 */
@RestController
@RequestMapping("/api/admin/refund-reasons")
@Tag(name = "管理端-售后原因", description = "售后原因字典的查询、新增、编辑与启停（仅 ADMIN，字典不分页）")
public class AdminRefundReasonController {

    private final RefundReasonService refundReasonService;

    public AdminRefundReasonController(RefundReasonService refundReasonService) {
        this.refundReasonService = refundReasonService;
    }

    @GetMapping
    @Operation(summary = "售后原因列表",
            description = "含停用项，按 sort_no、id 升序返回；可按 enabled 与 type（适用类型）过滤。")
    public R<List<Map<String, Object>>> list(
            @Parameter(description = "启用状态：1 启用 0 停用，空为全部") @RequestParam(required = false) Integer enabled,
            @Parameter(description = "适用类型：1 仅退款 2 退货退款 3 换货，空为全部")
            @RequestParam(required = false) Integer type) {
        return R.ok(refundReasonService.adminList(enabled, type));
    }

    @PostMapping
    @Operation(summary = "新增售后原因",
            description = "code 去空白转大写后唯一；typeScope 为位掩码（1 仅退款 2 退货退款 4 换货），"
                    + "sortNo 缺省 999；新增项默认启用。")
    public R<Map<String, Object>> create(@Valid @RequestBody RefundReasonRequest request) {
        return R.ok(refundReasonService.create(request));
    }

    @PutMapping("/{id}")
    @Operation(summary = "编辑售后原因",
            description = "允许修改 code 与 name；历史售后单的 reason 是申请当时的快照，不会随改名回刷。")
    public R<Map<String, Object>> update(
            @Parameter(description = "售后原因 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody RefundReasonRequest request) {
        return R.ok(refundReasonService.update(id, request));
    }

    @PutMapping("/{id}/status")
    @Operation(summary = "启停售后原因",
            description = "停用后买家下拉不再出现，历史单据与已提交的申请不受影响；字典不支持删除。")
    public R<Void> updateStatus(
            @Parameter(description = "售后原因 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody RefundReasonStatusRequest request) {
        refundReasonService.updateStatus(id, request.getEnabled());
        return R.ok();
    }
}
