package com.yichen.mall.inventory.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.inventory.dto.InventoryTurnoverViews;
import com.yichen.mall.inventory.service.InventoryTurnoverService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端库存周转与呆滞分析（仅 ADMIN，M66）。
 *
 * <p>三个端点全部<b>纯读</b>：不改库存、不写流水、不建单据。参数一律收 {@code String} 自解析——
 * {@code ?days=abc} / {@code ?limit=0} 不许变成 400 或 500，统一按「非法回落默认值」处理
 * （同 M63 的既有约定）。
 */
@Tag(name = "管理端库存周转", description = "库存周转与呆滞分析：区间汇总、SKU 排行、单 SKU 逐月销量（纯读）")
@RestController
@RequestMapping("/api/admin/inventory/turnover")
public class AdminInventoryTurnoverController {

    private final InventoryTurnoverService turnoverService;

    public AdminInventoryTurnoverController(InventoryTurnoverService turnoverService) {
        this.turnoverService = turnoverService;
    }

    @Operation(summary = "库存周转区间汇总",
            description = "统计区间左闭右开；销量按支付时间归集，退款/取消/超时均不回退（同商品销量口径，"
                    + "故与看板含退款的 GMV 不可互校）；库存金额按可用库存 × 成本价，缺价行为 null 且"
                    + "任一缺价则汇总为 null 并给 missingCostCount；只统计在售 SKU。"
                    + "days 只接受 30/90/180，其它值回落 90 且不报错。")
    @GetMapping("/summary")
    public R<InventoryTurnoverViews.Summary> summary(
            @Parameter(description = "统计区间天数，只接受 30/90/180，其它值回落 90", example = "90")
            @RequestParam(required = false) String days) {
        return R.ok(turnoverService.summary(days));
    }

    @Operation(summary = "库存周转 SKU 排行",
            description = "state 只接受 slow / dead / zero / all，未知值回落 slow；limit 1~50，"
                    + "越界或非数字回落 20；排序为库存金额降序（缺价行最后）→ 库存件数降序 → SKU ID 升序；"
                    + "与汇总接口同一份计算，不另写查询。")
    @GetMapping("/skus")
    public R<InventoryTurnoverViews.RankingView> skus(
            @Parameter(description = "统计区间天数，只接受 30/90/180，其它值回落 90", example = "90")
            @RequestParam(required = false) String days,
            @Parameter(description = "状态过滤：slow / dead / zero / all，未知回落 slow", example = "slow")
            @RequestParam(required = false) String state,
            @Parameter(description = "取前 N 条，1~50，越界或非数字回落 20", example = "20")
            @RequestParam(required = false) String limit) {
        return R.ok(turnoverService.skus(days, state, limit));
    }

    @Operation(summary = "单 SKU 逐月销量",
            description = "months 只接受 3/6/12，其它值回落 6；点集恒为 months 个（空月补 0）；"
                    + "SKU 不存在时不报错——名称与状态返回 null、点集仍补齐；"
                    + "周转天数与状态用与排行同一个 days 窗口算（days 只接受 30/90/180，回落 90），"
                    + "所以同一个 SKU 在列表与抽屉里不会出现两种结论。")
    @GetMapping("/sku-history")
    public R<InventoryTurnoverViews.HistoryView> skuHistory(
            @Parameter(description = "SKU ID", example = "1000")
            @RequestParam(required = false) String skuId,
            @Parameter(description = "统计月数，只接受 3/6/12，其它值回落 6", example = "6")
            @RequestParam(required = false) String months,
            @Parameter(description = "周转口径天数，只接受 30/90/180，其它值回落 90", example = "90")
            @RequestParam(required = false) String days) {
        return R.ok(turnoverService.skuHistory(skuId, months, days));
    }
}
