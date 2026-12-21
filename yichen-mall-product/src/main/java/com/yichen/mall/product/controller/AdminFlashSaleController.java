package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.product.dto.FlashSaleRequest;
import com.yichen.mall.product.dto.FlashSaleStatusRequest;
import com.yichen.mall.product.service.FlashSaleService;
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
 * 限时折扣管理接口（M31）：列表、新建、编辑、启停。
 */
@RestController
@RequestMapping("/api/admin/flash-sales")
@Tag(name = "限时折扣管理", description = "单品限时折扣活动的维护：列表 / 新建 / 编辑 / 启停")
public class AdminFlashSaleController {

    private final FlashSaleService flashSaleService;

    public AdminFlashSaleController(FlashSaleService flashSaleService) {
        this.flashSaleService = flashSaleService;
    }

    @Operation(summary = "活动列表",
            description = "按排序返回全部活动，带明细（SKU 名、原价、促销价、优惠额）与状态；"
                    + "enabled 按启停过滤，state 取 running/upcoming/ended/disabled")
    @GetMapping
    public R<List<Map<String, Object>>> list(
            @Parameter(description = "1 只看启用，0 只看停用，不传全部") @RequestParam(required = false) Integer enabled,
            @Parameter(description = "running / upcoming / ended / disabled") @RequestParam(required = false) String state) {
        return R.ok(flashSaleService.adminList(enabled, state));
    }

    @Operation(summary = "新建活动",
            description = "明细 1~50 条，促销价必须低于 SKU 原价；同一 SKU 与其他启用活动时间窗重叠会被拒绝")
    @PostMapping
    public R<Long> create(@Valid @RequestBody FlashSaleRequest request) {
        return R.ok(flashSaleService.create(request));
    }

    @Operation(summary = "编辑活动",
            description = "明细整组覆盖（旧明细逻辑删后重插）；历史订单明细是快照，不受影响")
    @PutMapping("/{id}")
    public R<Void> update(@PathVariable Long id, @Valid @RequestBody FlashSaleRequest request) {
        flashSaleService.update(id, request);
        return R.ok(null);
    }

    @Operation(summary = "启停活动",
            description = "只动开关，不改时间窗与明细；开启时若与进行中的活动规格重叠会被拒绝")
    @PutMapping("/{id}/status")
    public R<Void> updateStatus(@PathVariable Long id, @Valid @RequestBody FlashSaleStatusRequest request) {
        flashSaleService.updateStatus(id, request.getEnabled());
        return R.ok(null);
    }
}
