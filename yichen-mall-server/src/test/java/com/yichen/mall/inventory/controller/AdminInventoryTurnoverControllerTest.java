package com.yichen.mall.inventory.controller;

import com.yichen.mall.inventory.dto.InventoryTurnoverViews;
import com.yichen.mall.inventory.service.InventoryTurnoverService;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 库存周转控制器（M66）：三个端点路由与参数原样透传。
 *
 * <p>关键约定：{@code days / limit / months / skuId} 全部收 {@code String}——
 * {@code ?days=abc} 不许变成 400/500，必须原样交给服务层归一（同 M63）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AdminInventoryTurnoverControllerTest {

    @Mock
    private InventoryTurnoverService turnoverService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                new AdminInventoryTurnoverController(turnoverService)).build();
    }

    @Test
    void summaryReturnsView() throws Exception {
        when(turnoverService.summary(any())).thenReturn(new InventoryTurnoverViews.Summary(
                90, "近 90 天", "2026-09-28", "2026-12-27", 0, 0L, 0L,
                new BigDecimal("0.00"), 0, 0L, null, 0, 0, 0, List.of()));

        mockMvc.perform(get("/api/admin/inventory/turnover/summary").param("days", "90"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.days").value(90))
                .andExpect(jsonPath("$.data.label").value("近 90 天"));

        verify(turnoverService).summary(eq("90"));
    }

    @Test
    void summaryPassesIllegalDaysThroughInsteadOfFailing() throws Exception {
        when(turnoverService.summary(any())).thenReturn(new InventoryTurnoverViews.Summary(
                90, "近 90 天", "2026-09-28", "2026-12-27", 0, 0L, 0L,
                null, 0, 0L, null, 0, 0, 0, List.of()));

        mockMvc.perform(get("/api/admin/inventory/turnover/summary").param("days", "abc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(turnoverService).summary(eq("abc"));
    }

    @Test
    void skusPassesThreeParams() throws Exception {
        when(turnoverService.skus(any(), any(), any())).thenReturn(
                new InventoryTurnoverViews.RankingView(30, "dead", 5, List.of()));

        mockMvc.perform(get("/api/admin/inventory/turnover/skus")
                        .param("days", "30")
                        .param("state", "dead")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("dead"))
                .andExpect(jsonPath("$.data.limit").value(5));

        verify(turnoverService).skus(eq("30"), eq("dead"), eq("5"));
    }

    @Test
    void skusWithoutParamsPassesNulls() throws Exception {
        when(turnoverService.skus(isNull(), isNull(), isNull())).thenReturn(
                new InventoryTurnoverViews.RankingView(90, "slow", 20, List.of()));

        mockMvc.perform(get("/api/admin/inventory/turnover/skus"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("slow"));

        verify(turnoverService).skus(isNull(), isNull(), isNull());
    }

    @Test
    void skuHistoryPassesSkuIdMonthsAndDays() throws Exception {
        when(turnoverService.skuHistory(any(), any(), any())).thenReturn(
                new InventoryTurnoverViews.HistoryView(1000L, "SP000100-0001", "曜石黑", "易宸手机",
                        6, 90, 120, new BigDecimal("3600.0"), "DEAD", "呆滞", List.of()));

        mockMvc.perform(get("/api/admin/inventory/turnover/sku-history")
                        .param("skuId", "1000")
                        .param("months", "6")
                        .param("days", "90"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.skuNo").value("SP000100-0001"))
                .andExpect(jsonPath("$.data.days").value(90))
                .andExpect(jsonPath("$.data.stateLabel").value("呆滞"));

        verify(turnoverService).skuHistory(eq("1000"), eq("6"), eq("90"));
    }
}
