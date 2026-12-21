package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.trade.dto.PromotionRequest;
import com.yichen.mall.trade.dto.PromotionStatusRequest;
import com.yichen.mall.trade.service.PromotionService;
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
 * 管理端满减活动（M30）：列表、新建、编辑、启停。
 *
 * <p>不提供删除：活动结束或停用即可，历史订单的活动名是下单快照，与服务端规则解耦。
 */
@RestController
@RequestMapping("/api/admin/promotions")
@Tag(name = "管理端-满减活动", description = "阶梯满减活动的维护（仅 ADMIN）")
public class AdminPromotionController {

    private final PromotionService promotionService;

    public AdminPromotionController(PromotionService promotionService) {
        this.promotionService = promotionService;
    }

    @GetMapping
    @Operation(summary = "满减活动列表",
            description = "带档位、买家可见文案与状态（running/upcoming/ended/disabled）；"
                    + "state 可按状态过滤，enabled 可按启停过滤")
    public R<List<Map<String, Object>>> list(
            @Parameter(description = "启停过滤：1 启用 0 停用，留空返回全部") @RequestParam(required = false)
            Integer enabled,
            @Parameter(description = "状态过滤：running / upcoming / ended / disabled")
            @RequestParam(required = false) String state) {
        return R.ok(promotionService.adminList(enabled, state));
    }

    @PostMapping
    @Operation(summary = "新建满减活动",
            description = "档位 1~5 个，门槛不可重复，减免需小于门槛；名称租户内不可重名。"
                    + "新建后立即参与算价（除非 enabled=0）")
    public R<Long> create(@Valid @RequestBody PromotionRequest request) {
        return R.ok(promotionService.create(request));
    }

    @PutMapping("/{id}")
    @Operation(summary = "编辑满减活动",
            description = "档位整组覆盖（旧档位逻辑删除后重插）；历史订单金额与活动名是下单快照，不受影响")
    public R<Void> update(@Parameter(description = "活动 ID") @PathVariable Long id,
                          @Valid @RequestBody PromotionRequest request) {
        promotionService.update(id, request);
        return R.ok();
    }

    @PutMapping("/{id}/status")
    @Operation(summary = "启停满减活动", description = "只改开关，不动时间窗与档位；停用后不再命中")
    public R<Void> updateStatus(@Parameter(description = "活动 ID") @PathVariable Long id,
                                @Valid @RequestBody PromotionStatusRequest request) {
        promotionService.updateStatus(id, request.getEnabled());
        return R.ok();
    }
}
