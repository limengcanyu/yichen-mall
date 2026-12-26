package com.yichen.mall.discount.controller;

import com.yichen.mall.discount.dto.DiscountViews;
import com.yichen.mall.discount.service.DiscountService;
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
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 价格与让利复盘控制器（M68）：四个端点路由与参数原样透传。
 *
 * <p>关键约定：{@code days / type / limit} 全部收 {@code String} 且 {@code required=false}
 * ——{@code ?days=abc}、未知 {@code type}、{@code ?limit=0} 不许在 Web 层变成 400，
 * 必须原样交给服务层归一或报业务错误（同 M63 / M66 / M67）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AdminDiscountControllerTest {

    @Mock
    private DiscountService discountService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                new AdminDiscountController(discountService)).build();
    }

    @Test
    void summaryReturnsFourLayersAndLift() throws Exception {
        when(discountService.summary(isNull())).thenReturn(summaryOf(30));
        mockMvc.perform(get("/api/admin/discount/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.days").value(30))
                .andExpect(jsonPath("$.data.label").value("近 30 天"))
                .andExpect(jsonPath("$.data.orderCount").value(42))
                .andExpect(jsonPath("$.data.originalAmount").value(32800.00))
                .andExpect(jsonPath("$.data.flashAmount").value(2700.00))
                .andExpect(jsonPath("$.data.discountAmount").value(5460.00))
                .andExpect(jsonPath("$.data.discountRate").value(16.65))
                .andExpect(jsonPath("$.data.discountOrderCount").value(31))
                .andExpect(jsonPath("$.data.baseAov").value(480.00))
                .andExpect(jsonPath("$.data.liftRate").value(66.80));
        verify(discountService).summary(isNull());
    }

    @Test
    void summaryPassesRawDaysThrough() throws Exception {
        when(discountService.summary(any())).thenReturn(summaryOf(30));
        mockMvc.perform(get("/api/admin/discount/summary").param("days", "abc"))
                .andExpect(status().isOk());
        verify(discountService).summary("abc");
    }

    @Test
    void trendReturnsPointSet() throws Exception {
        when(discountService.trend(any())).thenReturn(new DiscountViews.Trend(7, List.of(
                new DiscountViews.Point("2026-12-26", "12-26", 3, new BigDecimal("2400.00"),
                        new BigDecimal("400.00"), new BigDecimal("16.67")))));
        mockMvc.perform(get("/api/admin/discount/trend").param("days", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.days").value(7))
                .andExpect(jsonPath("$.data.points.length()").value(1))
                .andExpect(jsonPath("$.data.points[0].label").value("12-26"))
                .andExpect(jsonPath("$.data.points[0].discountAmount").value(400.00));
        verify(discountService).trend("7");
    }

    @Test
    void sourcesPassesTypeDaysLimitRaw() throws Exception {
        when(discountService.sources(any(), any(), any())).thenReturn(new DiscountViews.Sources(
                "coupon", 5, new BigDecimal("900.00"), List.of(
                new DiscountViews.Item(7L, "优惠券#7", 3, new BigDecimal("300.00"),
                        new BigDecimal("33.33"), new BigDecimal("1000.00"), new BigDecimal("108.33")))));
        mockMvc.perform(get("/api/admin/discount/sources")
                        .param("type", "coupon").param("days", "90").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.type").value("coupon"))
                .andExpect(jsonPath("$.data.limit").value(5))
                .andExpect(jsonPath("$.data.items[0].id").value(7))
                .andExpect(jsonPath("$.data.items[0].share").value(33.33));
        verify(discountService).sources("coupon", "90", "5");
    }

    @Test
    void sourcesToleratesBadTypeWithoutError() throws Exception {
        when(discountService.sources(any(), any(), any())).thenReturn(new DiscountViews.Sources(
                "promotion", 10, new BigDecimal("0.00"), List.of()));
        mockMvc.perform(get("/api/admin/discount/sources")
                        .param("type", "zzz").param("limit", "abc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        verify(discountService).sources("zzz", null, "abc");
    }

    @Test
    void stackingReturnsFiveBuckets() throws Exception {
        when(discountService.stacking(any())).thenReturn(new DiscountViews.Stacking(39, List.of(
                new DiscountViews.Bucket(0, "无让利", 11, new BigDecimal("28.21"), new BigDecimal("0.00")),
                new DiscountViews.Bucket(1, "1 层", 21, new BigDecimal("53.85"), new BigDecimal("2100.00")))));
        mockMvc.perform(get("/api/admin/discount/stacking").param("days", "30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orderCount").value(39))
                .andExpect(jsonPath("$.data.buckets.length()").value(2))
                .andExpect(jsonPath("$.data.buckets[0].label").value("无让利"))
                .andExpect(jsonPath("$.data.buckets[1].orderCount").value(21));
        verify(discountService).stacking("30");
    }

    private DiscountViews.Summary summaryOf(int days) {
        return new DiscountViews.Summary(days, "近 " + days + " 天", "2026-11-26 18:30", "2026-12-26 18:30",
                42, new BigDecimal("32800.00"), new BigDecimal("30100.00"), new BigDecimal("2700.00"),
                new BigDecimal("1600.00"), new BigDecimal("900.00"), new BigDecimal("260.00"),
                new BigDecimal("5460.00"), new BigDecimal("16.65"), new BigDecimal("0.00"),
                new BigDecimal("27340.00"), new BigDecimal("26890.00"), new BigDecimal("640.24"),
                31, new BigDecimal("73.81"), 11, new BigDecimal("480.00"),
                new BigDecimal("800.65"), new BigDecimal("66.80"));
    }
}
