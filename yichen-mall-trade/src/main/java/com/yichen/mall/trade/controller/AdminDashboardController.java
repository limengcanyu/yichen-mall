package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.trade.service.DashboardService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端概览接口（仅 ADMIN）。
 */
@RestController
@RequestMapping("/api/admin/dashboard")
public class AdminDashboardController {

    private final DashboardService dashboardService;

    public AdminDashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    /** 订单总数、状态分布、待发货数、累计交易额与近 7 天趋势，全部数据库聚合。 */
    @GetMapping
    public R<Map<String, Object>> overview() {
        return R.ok(dashboardService.overview());
    }
}
