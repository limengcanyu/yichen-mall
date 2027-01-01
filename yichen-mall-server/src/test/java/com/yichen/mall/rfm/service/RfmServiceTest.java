package com.yichen.mall.rfm.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.rfm.dto.MemberRfmRows;
import com.yichen.mall.rfm.dto.MemberRfmViews;
import com.yichen.mall.rfm.mapper.MemberRfmQueryMapper;
import com.yichen.mall.trade.entity.MemberLevel;
import com.yichen.mall.trade.service.MemberLevelService;
import com.yichen.mall.trade.service.PointService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 会员 RFM 分层（M67）：窗口归一、九群映射、R 自然日差、中位数阈值、九群不变量（Σ人数 = 会员总数、
 * Σ净额 = 总净额）、本期未消费排序、画像三处兜底（会员不存在 / 未消费 / 脏状态码）。
 */
class RfmServiceTest {

    private MemberRfmQueryMapper queryMapper;

    private RfmService service;

    @BeforeEach
    void setUp() {
        queryMapper = mock(MemberRfmQueryMapper.class);
        MemberLevelService levelService = mock(MemberLevelService.class);
        MemberLevel level = mock(MemberLevel.class);
        when(level.getName()).thenReturn("黄金会员");
        when(levelService.levelOf(anyLong())).thenReturn(level);
        PointService pointService = mock(PointService.class);
        Map<String, Object> view = new HashMap<>();
        view.put("growth", 1200L);
        view.put("points", 340L);
        when(pointService.view(anyLong())).thenReturn(view);
        service = new RfmService(queryMapper, levelService, pointService);
    }

    @Test
    void normalizeDaysAcceptsOnlyThirtyNinetyOneEighty() {
        assertEquals(30, RfmService.normalizeDays("30"));
        assertEquals(90, RfmService.normalizeDays(" 90 "));
        assertEquals(180, RfmService.normalizeDays("180"));
    }

    @Test
    void normalizeDaysFallsBackToNinety() {
        assertEquals(90, RfmService.normalizeDays(null));
        assertEquals(90, RfmService.normalizeDays(""));
        assertEquals(90, RfmService.normalizeDays("7"));
        assertEquals(90, RfmService.normalizeDays("abc"));
        assertEquals(90, RfmService.normalizeDays("-90"));
    }

    @Test
    void normalizeLimitClampsToOneToFifty() {
        assertEquals(1, RfmService.normalizeLimit("1"));
        assertEquals(50, RfmService.normalizeLimit("50"));
        assertEquals(20, RfmService.normalizeLimit("0"));
        assertEquals(20, RfmService.normalizeLimit("51"));
        assertEquals(20, RfmService.normalizeLimit("x"));
        assertEquals(20, RfmService.normalizeLimit(null));
    }

    @Test
    void normalizeMonthsAcceptsThreeSixTwelve() {
        assertEquals(3, RfmService.normalizeMonths("3"));
        assertEquals(6, RfmService.normalizeMonths("6"));
        assertEquals(12, RfmService.normalizeMonths("12"));
        assertEquals(12, RfmService.normalizeMonths("9"));
        assertEquals(12, RfmService.normalizeMonths(null));
    }

    @Test
    void normalizeSegmentIsCaseInsensitiveAndFallsBackToChampion() {
        assertEquals("AT_RISK", RfmService.normalizeSegment("at_risk"));
        assertEquals("LAPSED", RfmService.normalizeSegment("  Lapsed "));
        assertEquals("CHAMPION", RfmService.normalizeSegment("unknown"));
        assertEquals("CHAMPION", RfmService.normalizeSegment(null));
        assertEquals("CHAMPION", RfmService.normalizeSegment("  "));
    }

    @Test
    void segmentOfCoversAllEightCombinations() {
        assertEquals("CHAMPION", RfmService.segmentOf(true, true, true));
        assertEquals("LOYAL", RfmService.segmentOf(false, true, true));
        assertEquals("POTENTIAL", RfmService.segmentOf(true, false, true));
        assertEquals("AT_RISK", RfmService.segmentOf(false, false, true));
        assertEquals("VALUE", RfmService.segmentOf(true, true, false));
        assertEquals("KEEP", RfmService.segmentOf(false, true, false));
        assertEquals("DEVELOP", RfmService.segmentOf(true, false, false));
        assertEquals("HIBERNATE", RfmService.segmentOf(false, false, false));
    }

    @Test
    void rDaysOfUsesCalendarDayDifferenceAndClampsNegative() {
        LocalDate today = LocalDate.of(2026, 12, 26);
        assertEquals(0, RfmService.rDaysOf(today.atTime(0, 1), today));
        assertEquals(1, RfmService.rDaysOf(today.minusDays(1).atTime(23, 59), today));
        assertEquals(30, RfmService.rDaysOf(today.minusDays(30).atStartOfDay(), today));
        assertEquals(0, RfmService.rDaysOf(null, today));
        assertEquals(0, RfmService.rDaysOf(today.plusDays(1).atStartOfDay(), today));
    }

    @Test
    void medianIntHandlesEmptyOddAndEven() {
        assertNull(RfmService.medianInt(List.of()));
        assertEquals(5, RfmService.medianInt(List.of(9, 5, 1)));
        assertEquals(2, RfmService.medianInt(List.of(1, 2)));
        assertEquals(3, RfmService.medianInt(List.of(1, 2, 4, 9)));
    }

    @Test
    void medianLongHandlesEvenWithRounding() {
        assertNull(RfmService.medianLong(List.of()));
        assertEquals(2L, RfmService.medianLong(List.of(1L, 3L)));
        assertEquals(4L, RfmService.medianLong(List.of(3L, 4L)));
        assertEquals(7L, RfmService.medianLong(List.of(7L)));
    }

    @Test
    void medianAmountKeepsTwoScales() {
        assertNull(RfmService.medianAmount(List.of()));
        assertEquals(new BigDecimal("12.50"),
                RfmService.medianAmount(List.of(new BigDecimal("10.00"), new BigDecimal("15.00"))));
        assertEquals(new BigDecimal("8.00"),
                RfmService.medianAmount(List.of(new BigDecimal("8.00"))));
        assertEquals(new BigDecimal("20.00"), RfmService.medianAmount(List.of(
                new BigDecimal("10.00"), new BigDecimal("20.00"), new BigDecimal("30.00"))));
    }

    @Test
    void percentOfGuardsZeroAndNullTotals() {
        assertEquals(new BigDecimal("0.0"), RfmService.percentOf(0L, 0L));
        assertEquals(new BigDecimal("33.3"), RfmService.percentOf(1L, 3L));
        assertEquals(new BigDecimal("50.0"), RfmService.percentOf(2L, 4L));
        assertEquals(new BigDecimal("0.0"),
                RfmService.percentOf(new BigDecimal("5.00"), null));
        assertEquals(new BigDecimal("0.0"),
                RfmService.percentOf(new BigDecimal("5.00"), BigDecimal.ZERO));
        assertEquals(new BigDecimal("25.0"),
                RfmService.percentOf(new BigDecimal("5.00"), new BigDecimal("20.00")));
    }

    @Test
    void segmentNamesKeepOrderAndActionsMatch() {
        assertEquals(9, RfmService.SEGMENT_NAMES.size());
        assertEquals(List.of("CHAMPION", "LOYAL", "POTENTIAL", "AT_RISK", "VALUE", "KEEP",
                "DEVELOP", "HIBERNATE", "LAPSED"),
                List.copyOf(RfmService.SEGMENT_NAMES.keySet()));
        assertEquals(RfmService.SEGMENT_NAMES.keySet(), RfmService.SEGMENT_ACTIONS.keySet());
        assertEquals("本期未消费", RfmService.SEGMENT_NAMES.get("LAPSED"));
    }

    @Test
    void labelRendersWindow() {
        assertEquals("近 30 天", RfmService.label(30));
        assertEquals("近 90 天", RfmService.label(90));
    }

    @Test
    void summaryWithNoActiveMembersLeavesAmountsNull() {
        when(queryMapper.members()).thenReturn(List.of(
                member(1L, "13900000001", LocalDateTime.of(2026, 1, 1, 10, 0)),
                member(2L, "13900000002", LocalDateTime.of(2026, 2, 1, 10, 0))));
        when(queryMapper.orderAggBetween(any(), any())).thenReturn(List.of());

        MemberRfmViews.Summary summary = service.summary("90");

        assertEquals(90, summary.days());
        assertEquals("近 90 天", summary.label());
        assertEquals(2L, summary.memberTotal());
        assertEquals(0L, summary.activeCount());
        assertEquals(2L, summary.lapsedCount());
        assertEquals(new BigDecimal("0.00"), summary.amountTotal());
        assertNull(summary.avgAmount());
        assertNull(summary.thresholds().rDays());
        assertNull(summary.thresholds().fOrders());
        assertNull(summary.thresholds().mAmount());
        assertEquals(9, summary.segments().size());
        assertEquals("LAPSED", summary.segments().get(8).code());
        assertEquals(2L, summary.segments().get(8).memberCount());
        assertEquals(new BigDecimal("0.00"), summary.segments().get(8).avgAmount());
    }

    @Test
    void summarySplitsNineSegmentsAndKeepsInvariants() {
        LocalDate today = LocalDate.now();
        when(queryMapper.members()).thenReturn(List.of(
                member(1L, "13900000001", today.minusDays(40).atStartOfDay()),
                member(2L, "13900000002", today.minusDays(30).atStartOfDay()),
                member(3L, "13900000003", today.minusDays(20).atStartOfDay()),
                member(4L, "13900000004", today.minusDays(10).atStartOfDay())));
        when(queryMapper.orderAggBetween(any(), any())).thenReturn(List.of(
                agg(1L, 1L, "100.00", today.atTime(9, 0)),
                agg(2L, 2L, "50.00", today.minusDays(1).atTime(9, 0)),
                agg(3L, 1L, "10.00", today.minusDays(30).atTime(9, 0))));

        MemberRfmViews.Summary summary = service.summary("90");

        assertEquals(4L, summary.memberTotal());
        assertEquals(3L, summary.activeCount());
        assertEquals(1L, summary.lapsedCount());
        assertEquals(Integer.valueOf(1), summary.thresholds().rDays());
        assertEquals(Long.valueOf(1L), summary.thresholds().fOrders());
        assertEquals(new BigDecimal("50.00"), summary.thresholds().mAmount());
        assertEquals(new BigDecimal("160.00"), summary.amountTotal());
        assertEquals(new BigDecimal("53.33"), summary.avgAmount());
        long memberSum = 0L;
        BigDecimal amountSum = BigDecimal.ZERO.setScale(2);
        for (MemberRfmViews.SegmentRow row : summary.segments()) {
            memberSum += row.memberCount();
            amountSum = amountSum.add(row.netAmount());
        }
        assertEquals(4L, memberSum);
        assertEquals(new BigDecimal("160.00"), amountSum);
        MemberRfmViews.SegmentRow champion = summary.segments().get(0);
        assertEquals("CHAMPION", champion.code());
        assertEquals(2L, champion.memberCount());
        assertEquals(new BigDecimal("75.00"), champion.avgAmount());
        assertEquals(new BigDecimal("150.00"), champion.netAmount());
        assertEquals(new BigDecimal("50.0"), champion.memberPercent());
        assertEquals(1L, segmentOf(summary, "KEEP").memberCount());
        assertEquals(1L, segmentOf(summary, "LAPSED").memberCount());
        assertEquals(0L, segmentOf(summary, "AT_RISK").memberCount());
    }

    @Test
    void membersFilterBySegmentAndTruncateByLimit() {
        LocalDate today = LocalDate.now();
        when(queryMapper.members()).thenReturn(List.of(
                member(1L, "13900000001", today.minusDays(40).atStartOfDay()),
                member(2L, "13900000002", today.minusDays(30).atStartOfDay()),
                member(3L, "13900000003", today.minusDays(20).atStartOfDay())));
        when(queryMapper.orderAggBetween(any(), any())).thenReturn(List.of(
                agg(1L, 3L, "300.00", today.atTime(9, 0)),
                agg(2L, 3L, "100.00", today.atTime(8, 0)),
                agg(3L, 3L, "20.00", today.minusDays(80).atTime(9, 0))));

        MemberRfmViews.MemberListView list = service.members("champion", "90", "1");

        assertEquals("CHAMPION", list.segment());
        assertEquals("重要价值客户", list.segmentName());
        assertEquals(90, list.days());
        assertEquals(1, list.limit());
        assertTrue(list.memberCount() >= 1L);
        assertEquals(1, list.items().size());
        assertEquals(1L, list.items().get(0).memberId());
        assertEquals("黄金会员", list.items().get(0).levelName());
        assertNotNull(list.items().get(0).lastPayTime());
    }

    @Test
    void membersReturnLapsedOrderedByCreatedAtDesc() {
        LocalDate today = LocalDate.now();
        when(queryMapper.members()).thenReturn(List.of(
                member(1L, "13900000001", today.minusDays(40).atStartOfDay()),
                member(2L, "13900000002", today.minusDays(30).atStartOfDay()),
                member(3L, "13900000003", today.minusDays(20).atStartOfDay())));
        when(queryMapper.orderAggBetween(any(), any())).thenReturn(List.of(
                agg(1L, 1L, "10.00", today.atTime(9, 0))));

        MemberRfmViews.MemberListView list = service.members("LAPSED", "90", "20");

        assertEquals("LAPSED", list.segment());
        assertEquals(2L, list.memberCount());
        assertEquals(3L, list.items().get(0).memberId());
        assertEquals(2L, list.items().get(1).memberId());
        assertNull(list.items().get(0).rDays());
        assertEquals(0L, list.items().get(0).orders());
        assertEquals(new BigDecimal("0.00"), list.items().get(0).netAmount());
    }

    @Test
    void profileThrowsWhenMemberMissing() {
        when(queryMapper.memberOf(anyLong())).thenReturn(null);

        BizException error = assertThrows(BizException.class,
                () -> service.profile("999", "90", "12"));
        assertEquals("会员不存在", error.getMessage());
    }

    @Test
    void profileReturnsLapsedForMemberWithoutOrders() {
        LocalDate today = LocalDate.now();
        when(queryMapper.memberOf(7L)).thenReturn(member(7L, "13900000007",
                today.minusDays(5).atStartOfDay()));
        when(queryMapper.members()).thenReturn(List.of(member(7L, "13900000007",
                today.minusDays(5).atStartOfDay())));
        when(queryMapper.orderAggBetween(any(), any())).thenReturn(List.of());
        when(queryMapper.monthAmountBetween(eq(7L), any(), any())).thenReturn(List.of());

        MemberRfmViews.Profile profile = service.profile("7", "90", "3");

        assertEquals("LAPSED", profile.segment());
        assertEquals("本期未消费", profile.segmentName());
        assertNull(profile.rDays());
        assertEquals(0L, profile.orders());
        assertEquals(new BigDecimal("0.00"), profile.netAmount());
        assertNull(profile.thresholds().rDays());
        assertEquals(1200L, profile.growth());
        assertEquals(340L, profile.points());
        assertEquals(3, profile.months().size());
        assertEquals(LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM")),
                profile.months().get(2).month());
        assertEquals(new BigDecimal("0.00"), profile.months().get(2).netAmount());
        assertTrue(profile.recentOrders().isEmpty());
    }

    @Test
    void profileCarriesThresholdsMonthsAndRecentOrders() {
        LocalDate today = LocalDate.now();
        String thisMonth = today.format(DateTimeFormatter.ofPattern("yyyy-MM"));
        when(queryMapper.memberOf(1L)).thenReturn(member(1L, "13900000001",
                today.minusDays(200).atStartOfDay()));
        when(queryMapper.members()).thenReturn(List.of(
                member(1L, "13900000001", today.minusDays(200).atStartOfDay()),
                member(2L, "13900000002", today.minusDays(100).atStartOfDay())));
        when(queryMapper.orderAggBetween(any(), any())).thenReturn(List.of(
                agg(1L, 2L, "240.00", today.minusDays(2).atTime(10, 0)),
                agg(2L, 1L, "60.00", today.minusDays(4).atTime(10, 0))));
        when(queryMapper.monthAmountBetween(eq(1L), any(), any())).thenReturn(List.of(
                new MemberRfmRows.MonthAmount(thisMonth, new BigDecimal("240.00"))));
        when(queryMapper.recentOrders(eq(1L), eq(10))).thenReturn(List.of(
                new MemberRfmRows.OrderRow("YC20261226001", today.atTime(10, 0),
                        new BigDecimal("300.00"), new BigDecimal("60.00"), 3),
                new MemberRfmRows.OrderRow("YC20261226002", today.minusDays(1).atTime(10, 0),
                        new BigDecimal("99.00"), BigDecimal.ZERO, 99)));

        MemberRfmViews.Profile profile = service.profile("1", "90", "6");

        assertEquals("CHAMPION", profile.segment());
        assertEquals(Integer.valueOf(2), profile.rDays());
        assertEquals(2L, profile.orders());
        assertEquals(new BigDecimal("240.00"), profile.netAmount());
        assertEquals(Integer.valueOf(3), profile.thresholds().rDays());
        assertEquals(Long.valueOf(2L), profile.thresholds().fOrders());
        assertEquals(new BigDecimal("150.00"), profile.thresholds().mAmount());
        assertEquals(6, profile.months().size());
        assertEquals(new BigDecimal("240.00"), profile.months().get(5).netAmount());
        // 末月是当月，跨月/跨年时不能写死月份标签（2027-01-01 收口时曾红）
        assertEquals(today.getMonthValue() + "月", profile.months().get(5).label());
        assertEquals(2, profile.recentOrders().size());
        assertEquals("已完成", profile.recentOrders().get(0).statusLabel());
        assertEquals(new BigDecimal("300.00"), profile.recentOrders().get(0).payAmount());
        assertEquals(new BigDecimal("60.00"), profile.recentOrders().get(0).refundedAmount());
        assertEquals("99", profile.recentOrders().get(1).statusLabel());
    }

    private static MemberRfmViews.SegmentRow segmentOf(MemberRfmViews.Summary summary, String code) {
        return summary.segments().stream().filter(row -> code.equals(row.code()))
                .findFirst().orElseThrow();
    }

    private static MemberRfmRows.MemberRow member(Long id, String phone, LocalDateTime createdAt) {
        return new MemberRfmRows.MemberRow(id, phone, "会员" + id, 1, createdAt, 1200L);
    }

    private static MemberRfmRows.MemberOrderAgg agg(Long userId, Long orderCount, String net,
                                                    LocalDateTime lastPayTime) {
        return new MemberRfmRows.MemberOrderAgg(userId, orderCount, new BigDecimal(net),
                lastPayTime);
    }
}
