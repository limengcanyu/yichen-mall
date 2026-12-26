package com.yichen.mall.product.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.StocktakeTrendRows;
import com.yichen.mall.product.dto.StocktakeTrendViews;
import com.yichen.mall.product.mapper.StocktakeItemMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 盘点差异分析（M63）：区间归一与左闭右开、空月补零、三视图口径、方向/条数回落与拒绝、
 * 单 SKU 历史取最近快照名。
 *
 * <p>SQL 本身（分桶、聚合、GROUP_CONCAT 取最近差异）在第 39 套 e2e 里跑真实库验证，
 * 这里只钉服务层的算术与参数下传。
 */
class StocktakeTrendServiceTest {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");

    private StocktakeItemMapper itemMapper;
    private StocktakeTrendService service;

    @BeforeEach
    void setUp() {
        itemMapper = mock(StocktakeItemMapper.class);
        service = new StocktakeTrendService(itemMapper);
    }

    @Test
    void trendDefaultsToSixMonthsWithHalfOpenRange() {
        when(itemMapper.monthBuckets(any(), any())).thenReturn(List.of());

        StocktakeTrendViews.TrendView view = service.trend(null);

        assertEquals(6, view.months());
        assertEquals(6, view.points().size());
        LocalDate firstOfThisMonth = LocalDate.now().withDayOfMonth(1);
        LocalDate start = firstOfThisMonth.minusMonths(5);
        assertEquals(start.toString(), view.from());
        assertEquals(firstOfThisMonth.plusMonths(1).toString(), view.to());

        ArgumentCaptor<LocalDateTime> from = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> to = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(itemMapper).monthBuckets(from.capture(), to.capture());
        assertEquals(start.atStartOfDay(), from.getValue());
        assertEquals(firstOfThisMonth.plusMonths(1).atStartOfDay(), to.getValue());
        assertEquals(start.format(MONTH), view.points().get(0).month());
    }

    @Test
    void trendAcceptsOnlyThreeSixTwelve() {
        when(itemMapper.monthBuckets(any(), any())).thenReturn(List.of());

        assertEquals(3, service.trend(3).points().size());
        assertEquals(12, service.trend(12).points().size());
        assertEquals(6, StocktakeTrendService.normalizeMonths(5));
        assertEquals(6, StocktakeTrendService.normalizeMonths(0));
        assertEquals(6, StocktakeTrendService.normalizeMonths(-1));
    }

    @Test
    void trendFillsEmptyMonthsWithZeros() {
        LocalDate firstOfThisMonth = LocalDate.now().withDayOfMonth(1);
        String thisMonth = firstOfThisMonth.format(MONTH);
        when(itemMapper.monthBuckets(any(), any())).thenReturn(List.of(
                new StocktakeTrendRows.MonthBucket(thisMonth, 2, 37, 40, 5, 9L, 14L)));

        StocktakeTrendViews.TrendView view = service.trend(3);

        assertEquals(3, view.points().size());
        StocktakeTrendViews.Point last = view.points().get(2);
        assertEquals(thisMonth, last.month());
        assertEquals(firstOfThisMonth.getMonthValue() + "月", last.label());
        assertEquals(2, last.finishedCount());
        assertEquals(37, last.skuCount());
        assertEquals(40, last.countedLines());
        assertEquals(5, last.diffLines());
        assertEquals(9L, last.gainQty());
        assertEquals(14L, last.lossQty());
        assertEquals(-5L, last.netQty());

        StocktakeTrendViews.Point empty = view.points().get(0);
        assertEquals(0, empty.finishedCount());
        assertEquals(0L, empty.gainQty());
        assertEquals(0L, empty.netQty());
    }

    @Test
    void rankingDefaultsToLossAndTen() {
        when(itemMapper.skuRanking(any(), any(), eq("loss"), eq(10))).thenReturn(List.of());

        StocktakeTrendViews.RankingView view = service.skuRanking(null, null, null);

        assertEquals("loss", view.direction());
        assertEquals(10, view.limit());
        assertEquals(6, view.months());
        assertTrue(view.items().isEmpty());
    }

    @Test
    void rankingFallsBackOnUnknownDirection() {
        when(itemMapper.skuRanking(any(), any(), any(), anyInt())).thenReturn(List.of());

        assertEquals("loss", service.skuRanking(6, "xx", 10).direction());
        assertEquals("gain", service.skuRanking(6, "GAIN", 10).direction());
    }

    @Test
    void rankingRejectsOutOfRangeLimit() {
        BizException tooMany = assertThrows(BizException.class,
                () -> service.skuRanking(6, "loss", 21));
        assertEquals("排行条数只能是 1~20 条", tooMany.getMessage());
        assertThrows(BizException.class, () -> service.skuRanking(6, "loss", 0));
    }

    @Test
    void rankingComputesNetAndTakesLatestDiff() {
        LocalDateTime last = LocalDateTime.of(2026, 12, 20, 10, 0);
        LocalDateTime older = LocalDateTime.of(2026, 11, 18, 9, 30);
        when(itemMapper.skuRanking(any(), any(), any(), anyInt())).thenReturn(List.of(
                new StocktakeTrendRows.RankingRow(1000L, "SP000100-1000", "星辰 X1", "星辰 X1",
                        3, 4L, 11L, last)));
        when(itemMapper.skuRecentDiffs(any(), any(), any())).thenReturn(List.of(
                new StocktakeTrendRows.RecentRow(1000L, -2, last),
                new StocktakeTrendRows.RecentRow(1000L, 5, older)));

        StocktakeTrendViews.Ranking row = service.skuRanking(6, "loss", 10).items().get(0);

        assertEquals(1000L, row.skuId());
        assertEquals("SP000100-1000", row.skuNo());
        assertEquals(3, row.times());
        assertEquals(4L, row.gainQty());
        assertEquals(11L, row.lossQty());
        assertEquals(-7L, row.netQty());
        assertEquals(-2, row.lastDiff());
        assertEquals(last, row.lastFinishedAt());
    }

    @Test
    void rankingLastDiffDefaultsZeroWhenNoRecentRow() {
        when(itemMapper.skuRanking(any(), any(), any(), anyInt())).thenReturn(List.of(
                new StocktakeTrendRows.RankingRow(7L, "SP1", "A", "B", 1, 0L, 3L, null)));
        when(itemMapper.skuRecentDiffs(any(), any(), any())).thenReturn(List.of());

        StocktakeTrendViews.Ranking row = service.skuRanking(6, "loss", 10).items().get(0);

        assertEquals(0, row.lastDiff());
        assertEquals(-3L, row.netQty());
    }

    @Test
    void historyRequiresSkuId() {
        assertEquals("请指定 SKU", assertThrows(BizException.class,
                () -> service.skuHistory(null, 12)).getMessage());
        assertThrows(BizException.class, () -> service.skuHistory(0L, 12));
    }

    @Test
    void historyEmptyWhenNoRows() {
        when(itemMapper.skuHistory(eq(9L), any(), any())).thenReturn(List.of());

        StocktakeTrendViews.SkuHistoryView view = service.skuHistory(9L, null);

        assertEquals(9L, view.skuId());
        assertNull(view.skuNo());
        assertNull(view.skuName());
        assertNull(view.spuName());
        assertTrue(view.points().isEmpty());
    }

    @Test
    void historyKeepsOrderAndTakesLatestSnapshotName() {
        LocalDateTime newer = LocalDateTime.of(2026, 12, 20, 10, 0);
        LocalDateTime older = LocalDateTime.of(2026, 11, 18, 9, 30);
        when(itemMapper.skuHistory(eq(1000L), any(), any())).thenReturn(List.of(
                new StocktakeTrendRows.HistoryRow(2L, "PC20261226000002", newer,
                        "SP000100-1000", "星辰 X1 曜石黑 128G", "星辰 X1", 117, 115, -2),
                new StocktakeTrendRows.HistoryRow(1L, "PC20261118000001", older,
                        "SP000100-1000", "星辰 X1 旧名", "星辰 X1", 120, 121, 1)));

        StocktakeTrendViews.SkuHistoryView view = service.skuHistory(1000L, 12);

        assertEquals("星辰 X1 曜石黑 128G", view.skuName());
        assertEquals(2, view.points().size());
        assertEquals("PC20261226000002", view.points().get(0).stocktakeNo());
        assertEquals(-2, view.points().get(0).diffQty());
        assertEquals(1, view.points().get(1).diffQty());
    }

    @Test
    void historyQueryIgnoresMissingCountedQtyBySql() {
        // 口径在 SQL：只取 status=3 且 counted_qty IS NOT NULL；这里只确认区间参数按 months 下传。
        when(itemMapper.skuHistory(eq(1L), any(), any())).thenReturn(List.of());

        service.skuHistory(1L, 3);

        ArgumentCaptor<LocalDateTime> from = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(itemMapper).skuHistory(eq(1L), from.capture(), any());
        LocalDate firstOfThisMonth = LocalDate.now().withDayOfMonth(1);
        assertEquals(firstOfThisMonth.minusMonths(2).atStartOfDay(), from.getValue());
    }

    @Test
    void labelOfMonth() {
        assertEquals("1月", StocktakeTrendService.labelOf("2026-01"));
        assertEquals("12月", StocktakeTrendService.labelOf("2026-12"));
    }

    @Test
    void normalizeLimitDefaultsAndUpperBound() {
        assertEquals(10, StocktakeTrendService.normalizeLimit(null));
        assertEquals(1, StocktakeTrendService.normalizeLimit(1));
        assertEquals(20, StocktakeTrendService.normalizeLimit(20));
    }

    @Test
    void rankingUsesHalfOpenRange() {
        when(itemMapper.skuRanking(any(), any(), any(), anyInt())).thenReturn(List.of());

        service.skuRanking(3, "loss", 10);

        ArgumentCaptor<LocalDateTime> to = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(itemMapper).skuRanking(any(), to.capture(), eq("loss"), eq(10));
        LocalDate firstOfThisMonth = LocalDate.now().withDayOfMonth(1);
        assertEquals(firstOfThisMonth.plusMonths(1).atStartOfDay(), to.getValue());
    }
}
