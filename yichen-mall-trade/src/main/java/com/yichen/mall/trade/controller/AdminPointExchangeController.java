package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.trade.dto.PointExchangeRequest;
import com.yichen.mall.trade.dto.PointExchangeStatusRequest;
import com.yichen.mall.trade.service.PointExchangeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 管理端积分兑换配置（M35）。
 *
 * <p>同一张券只允许一条配置；编辑不允许换券（换券请删了重建，避免已兑换记录口径漂移）。
 */
@RestController
@RequestMapping("/api/admin/point-exchanges")
@Tag(name = "积分兑换配置管理", description = "积分兑券的配置、积分定价与启停")
public class AdminPointExchangeController {

    private final PointExchangeService pointExchangeService;

    public AdminPointExchangeController(PointExchangeService pointExchangeService) {
        this.pointExchangeService = pointExchangeService;
    }

    @Operation(summary = "兑换配置列表", description = "返回全部配置（含停用），couponInvalid=true 表示券已停用/过期/被删")
    @GetMapping
    public R<List<Map<String, Object>>> list() {
        return R.ok(pointExchangeService.adminList());
    }

    @Operation(summary = "新建兑换配置", description = "同一张券只能配置一次；所需积分 1–100000")
    @PostMapping
    public R<Map<String, Object>> create(@RequestBody PointExchangeRequest request) {
        return R.ok(pointExchangeService.adminCreate(request));
    }

    @Operation(summary = "编辑兑换配置", description = "只改所需积分 / 排序 / 启停；传不同 couponId 会被拒绝")
    @PutMapping("/{id}")
    public R<Map<String, Object>> update(
            @Parameter(description = "兑换配置 ID") @PathVariable Long id,
            @RequestBody PointExchangeRequest request) {
        return R.ok(pointExchangeService.adminUpdate(id, request));
    }

    @Operation(summary = "启用/停用兑换配置", description = "enabled：1 启用 0 停用；停用后列表不展示、也不能兑换")
    @PutMapping("/{id}/status")
    public R<Map<String, Object>> status(
            @Parameter(description = "兑换配置 ID") @PathVariable Long id,
            @RequestBody PointExchangeStatusRequest request) {
        return R.ok(pointExchangeService.adminStatus(id, request.getEnabled()));
    }
}
