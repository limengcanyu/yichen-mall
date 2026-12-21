package com.yichen.mall.dashboard.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.dashboard.dto.DashboardOverview;
import com.yichen.mall.dashboard.service.DashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端运营看板（仅 ADMIN）。
 *
 * <p>M26 把一期只做累计口径的概览升级为区间口径：一次请求返回区间 KPI、环比、按天趋势、
 * 全量待办、热销 Top 5 与低库存 Top 10。口径见 {@code docs/设计_M26-运营看板.md}。
 */
@Tag(name = "管理端看板", description = "工作台运营看板：区间 KPI、环比、趋势、待办、热销与低库存")
@RestController
@RequestMapping("/api/admin/dashboard")
public class AdminDashboardController {

    private final DashboardService dashboardService;

    public AdminDashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @Operation(summary = "运营看板概览",
            description = "统计区间左闭右开，GMV 按支付时间归集（含之后退款的单），净 GMV 另扣区间内已退款金额；"
                    + "环比上期为 0 时返回 null；待办为全量累计值，不随区间变化。days 只接受 1/7/30，"
                    + "其它值回落 7 且不报错。")
    @GetMapping
    public R<DashboardOverview> overview(
            @Parameter(description = "统计区间天数，只接受 1/7/30，其它值回落 7", example = "7")
            @RequestParam(required = false) Integer days) {
        return R.ok(dashboardService.overview(days));
    }
}
