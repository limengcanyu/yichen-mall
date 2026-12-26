package com.yichen.mall.rfm.controller;

import com.yichen.mall.rfm.dto.MemberRfmViews;
import com.yichen.mall.rfm.service.RfmService;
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
 * 会员 RFM 控制器（M67）：三个端点路由与参数原样透传。
 *
 * <p>关键约定：{@code days / segment / limit / months / id} 全部收 {@code String} 且一律
 * {@code required=false}——{@code ?days=abc}、{@code ?limit=0}、未知 {@code segment} 不许变成 400/500，
 * 必须原样交给服务层归一（同 M63 / M66）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AdminMemberRfmControllerTest {

    @Mock
    private RfmService rfmService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                new AdminMemberRfmController(rfmService)).build();
    }

    @Test
    void summaryReturnsNineSegmentsAndThresholds() throws Exception {
        when(rfmService.summary(isNull())).thenReturn(summaryOf(90));
        mockMvc.perform(get("/api/admin/members/rfm/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.days").value(90))
                .andExpect(jsonPath("$.data.label").value("近 90 天"))
                .andExpect(jsonPath("$.data.memberTotal").value(4))
                .andExpect(jsonPath("$.data.activeCount").value(3))
                .andExpect(jsonPath("$.data.lapsedCount").value(1))
                .andExpect(jsonPath("$.data.amountTotal").value(160.00))
                .andExpect(jsonPath("$.data.avgAmount").value(53.33))
                .andExpect(jsonPath("$.data.thresholds.rDays").value(1))
                .andExpect(jsonPath("$.data.thresholds.fOrders").value(1))
                .andExpect(jsonPath("$.data.thresholds.mAmount").value(50.00))
                .andExpect(jsonPath("$.data.segments.length()").value(9))
                .andExpect(jsonPath("$.data.segments[0].code").value("CHAMPION"))
                .andExpect(jsonPath("$.data.segments[8].code").value("LAPSED"));
        verify(rfmService).summary(isNull());
    }

    @Test
    void summaryPassesRawDaysThrough() throws Exception {
        when(rfmService.summary(any())).thenReturn(summaryOf(90));
        mockMvc.perform(get("/api/admin/members/rfm/summary").param("days", "abc"))
                .andExpect(status().isOk());
        verify(rfmService).summary("abc");
    }

    @Test
    void membersPassesQueryParamsRaw() throws Exception {
        when(rfmService.members(any(), any(), any())).thenReturn(new MemberRfmViews.MemberListView(
                "AT_RISK", "重要挽留客户", 30, 5, 1L,
                List.of(new MemberRfmViews.MemberRowView(12L, "13900000012", "张三", 1,
                        "黄金会员", 41, 3L, new BigDecimal("240.00"), "2026-11-15 10:00",
                        "2026-03-11 15:04"))));

        mockMvc.perform(get("/api/admin/members/rfm/members")
                        .param("segment", "at_risk").param("days", "30").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.segment").value("AT_RISK"))
                .andExpect(jsonPath("$.data.segmentName").value("重要挽留客户"))
                .andExpect(jsonPath("$.data.memberCount").value(1))
                .andExpect(jsonPath("$.data.items[0].memberId").value(12))
                .andExpect(jsonPath("$.data.items[0].netAmount").value(240.00))
                .andExpect(jsonPath("$.data.items[0].orders").value(3));
        verify(rfmService).members("at_risk", "30", "5");
    }

    @Test
    void membersToleratesBadParamsWithoutError() throws Exception {
        when(rfmService.members(any(), any(), any())).thenReturn(new MemberRfmViews.MemberListView(
                "CHAMPION", "重要价值客户", 90, 20, 0L, List.of()));
        mockMvc.perform(get("/api/admin/members/rfm/members")
                        .param("segment", "zzz").param("days", "7").param("limit", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        verify(rfmService).members("zzz", "7", "0");
    }

    @Test
    void profilePassesPathAndParamsRaw() throws Exception {
        when(rfmService.profile(any(), any(), any())).thenReturn(new MemberRfmViews.Profile(
                12L, "13900000012", "张三", 1, "黄金会员", 1200L, 340L,
                "LAPSED", "本期未消费", null, 0L, new BigDecimal("0.00"),
                new MemberRfmViews.Thresholds(null, null, null),
                List.of(new MemberRfmViews.MonthPoint("2026-12", "12月", new BigDecimal("0.00"))),
                List.of()));

        mockMvc.perform(get("/api/admin/members/rfm/members/12/profile")
                        .param("days", "180").param("months", "6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.memberId").value(12))
                .andExpect(jsonPath("$.data.segment").value("LAPSED"))
                .andExpect(jsonPath("$.data.rDays").doesNotExist())
                .andExpect(jsonPath("$.data.growth").value(1200))
                .andExpect(jsonPath("$.data.points").value(340))
                .andExpect(jsonPath("$.data.months.length()").value(1));
        verify(rfmService).profile("12", "180", "6");
    }

    private static MemberRfmViews.Summary summaryOf(int days) {
        return new MemberRfmViews.Summary(days, "近 " + days + " 天",
                "2026-09-27 10:00", "2026-12-26 10:00",
                4L, 3L, 1L, new BigDecimal("160.00"), new BigDecimal("53.33"),
                new MemberRfmViews.Thresholds(1, 1L, new BigDecimal("50.00")),
                List.of(
                        new MemberRfmViews.SegmentRow("CHAMPION", "重要价值客户", 2L,
                                new BigDecimal("50.0"), new BigDecimal("150.00"),
                                new BigDecimal("93.8"), new BigDecimal("75.00"), "重点维护"),
                        new MemberRfmViews.SegmentRow("LOYAL", "重要保持客户", 0L,
                                new BigDecimal("0.0"), new BigDecimal("0.00"),
                                new BigDecimal("0.0"), new BigDecimal("0.00"), "该回访了"),
                        new MemberRfmViews.SegmentRow("POTENTIAL", "重要发展客户", 0L,
                                new BigDecimal("0.0"), new BigDecimal("0.00"),
                                new BigDecimal("0.0"), new BigDecimal("0.00"), "提频"),
                        new MemberRfmViews.SegmentRow("AT_RISK", "重要挽留客户", 0L,
                                new BigDecimal("0.0"), new BigDecimal("0.00"),
                                new BigDecimal("0.0"), new BigDecimal("0.00"), "优先挽留"),
                        new MemberRfmViews.SegmentRow("VALUE", "一般价值客户", 0L,
                                new BigDecimal("0.0"), new BigDecimal("0.00"),
                                new BigDecimal("0.0"), new BigDecimal("0.00"), "提客单"),
                        new MemberRfmViews.SegmentRow("KEEP", "一般保持客户", 1L,
                                new BigDecimal("25.0"), new BigDecimal("10.00"),
                                new BigDecimal("6.3"), new BigDecimal("10.00"), "低成本唤醒"),
                        new MemberRfmViews.SegmentRow("DEVELOP", "一般发展客户", 0L,
                                new BigDecimal("0.0"), new BigDecimal("0.00"),
                                new BigDecimal("0.0"), new BigDecimal("0.00"), "培养习惯"),
                        new MemberRfmViews.SegmentRow("HIBERNATE", "一般挽留客户", 0L,
                                new BigDecimal("0.0"), new BigDecimal("0.00"),
                                new BigDecimal("0.0"), new BigDecimal("0.00"), "不投入"),
                        new MemberRfmViews.SegmentRow("LAPSED", "本期未消费", 1L,
                                new BigDecimal("25.0"), new BigDecimal("0.00"),
                                new BigDecimal("0.0"), new BigDecimal("0.00"), "唤醒")));
    }
}
