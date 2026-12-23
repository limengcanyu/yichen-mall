package com.yichen.mall.dashboard.controller;

import com.yichen.mall.dashboard.dto.DashboardOverview;
import com.yichen.mall.dashboard.dto.ShopDashboardView;
import com.yichen.mall.dashboard.service.DashboardService;
import com.yichen.mall.dashboard.service.ShopDashboardService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端看板控制器：单店概览与跨店看板两个端点、days 透传。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AdminDashboardControllerTest {

    @Mock
    private DashboardService dashboardService;

    @Mock
    private ShopDashboardService shopDashboardService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                new AdminDashboardController(dashboardService, shopDashboardService)).build();
    }

    @Test
    void overviewReturnsMetrics() throws Exception {
        DashboardOverview.Metrics metrics = new DashboardOverview.Metrics(new BigDecimal("100.00"),
                new BigDecimal("100.00"), 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, 0, 0, 0, null);
        when(dashboardService.overview(any())).thenReturn(new DashboardOverview(
                new DashboardOverview.Range(7, "近 7 天", "2026-12-17", "2026-12-23"),
                metrics, metrics, List.of(), List.of(), List.of(),
                new DashboardOverview.Todos(0, 0, 0, 0, 0, 0), 0, java.util.Map.of(),
                BigDecimal.ZERO));

        mockMvc.perform(get("/api/admin/dashboard").param("days", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.range.days").value(7))
                .andExpect(jsonPath("$.data.metrics.gmv").value(100.00));
    }

    @Test
    void shopsEndpointReturnsCrossShopView() throws Exception {
        ShopDashboardView view = new ShopDashboardView(
                new ShopDashboardView.Range(7, "近 7 天", "2026-12-17", "2026-12-23"),
                new ShopDashboardView.Totals(new BigDecimal("300.00"), new BigDecimal("300.00"),
                        BigDecimal.ZERO, BigDecimal.ZERO, 3, 3, new BigDecimal("100.00"), 1, 1, 5,
                        new ShopDashboardView.Todos(1, 0, 0, 0, 0)),
                List.of(new ShopDashboardView.ShopMetrics(0, "plat", "平台自营", true, 1, false, null, null,
                        false, true,
                        new BigDecimal("300.00"), new BigDecimal("300.00"), BigDecimal.ZERO,
                        BigDecimal.ZERO, 3, 3, new BigDecimal("100.00"), 1, 1, 5,
                        new ShopDashboardView.Todos(1, 0, 0, 0, 0))));
        when(shopDashboardService.overview(any())).thenReturn(view);

        mockMvc.perform(get("/api/admin/dashboard/shops").param("days", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total.gmv").value(300.00))
                .andExpect(jsonPath("$.data.shops[0].code").value("plat"))
                .andExpect(jsonPath("$.data.shops[0].platform").value(true));

        verify(shopDashboardService).overview(7);
    }

    @Test
    void shopsEndpointToleratesMissingDays() throws Exception {
        when(shopDashboardService.overview(null)).thenReturn(new ShopDashboardView(
                new ShopDashboardView.Range(7, "近 7 天", "2026-12-17", "2026-12-23"),
                new ShopDashboardView.Totals(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                        BigDecimal.ZERO, 0, 0, BigDecimal.ZERO, 0, 0, 0,
                        new ShopDashboardView.Todos(0, 0, 0, 0, 0)),
                List.of()));

        mockMvc.perform(get("/api/admin/dashboard/shops"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.range.days").value(7));
    }
}
