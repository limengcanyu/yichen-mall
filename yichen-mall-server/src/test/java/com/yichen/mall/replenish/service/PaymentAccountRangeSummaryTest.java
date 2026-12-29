package com.yichen.mall.replenish.service;

import com.yichen.mall.replenish.dto.PaymentAccountViews;
import com.yichen.mall.replenish.mapper.AccountCloseItemMapper;
import com.yichen.mall.replenish.mapper.ClosedPeriodRow;
import com.yichen.mall.replenish.mapper.JournalDayRow;
import com.yichen.mall.replenish.mapper.PaymentAccountMapper;
import com.yichen.mall.replenish.mapper.PaymentAccountRow;
import com.yichen.mall.replenish.mapper.RangeBreakdownRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * 区间摘要与「已结账」口径（M75）：{@code rangeSummary} 与日记账共用同一份逐日聚合、
 * {@code from} 早于期初时按期初起算、已结账末日后的日初从快照期末重新起算、
 * 快照末日给 {@code snapshotClosing/variance}、未结账账户不留任何快照痕迹。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentAccountRangeSummaryTest {

    private static final long ACCOUNT_ID = 7L;
    private static final LocalDate OPENING = LocalDate.of(2026, 1, 1);
    private static final LocalDate SNAP_END = LocalDate.of(2026, 12, 3);

    @Mock
    private PaymentAccountMapper accountMapper;

    @Mock
    private AccountCloseItemMapper closeItemMapper;

    private PaymentAccountService service;

    @BeforeEach
    void setUp() {
        service = new PaymentAccountService(accountMapper, closeItemMapper);
    }

    // ---------- 区间摘要 ----------

    @Test
    void rangeSummaryUsesDailyFlowsAndBreakdown() {
        when(accountMapper.selectDailyFlows(eq(ACCOUNT_ID), any(), any())).thenReturn(List.of(
                new JournalDayRow(LocalDate.of(2026, 12, 2), new BigDecimal("1200.00"), BigDecimal.ZERO),
                new JournalDayRow(LocalDate.of(2026, 12, 4), BigDecimal.ZERO, new BigDecimal("1100.00"))));
        when(accountMapper.selectRangeBreakdown(eq(ACCOUNT_ID), any(), any(), any(), any())).thenReturn(List.of(
                new RangeBreakdownRow(1, new BigDecimal("1200.00")),
                new RangeBreakdownRow(2, new BigDecimal("300.00")),
                new RangeBreakdownRow(3, new BigDecimal("800.00"))));

        PaymentAccountViews.RangeSummary summary = service.rangeSummary(row(),
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 4));

        assertEquals(0, new BigDecimal("50000.00").compareTo(summary.openingBalance()));
        assertEquals(0, new BigDecimal("1200.00").compareTo(summary.inflow()));
        assertEquals(0, new BigDecimal("1100.00").compareTo(summary.outflow()));
        assertEquals(0, new BigDecimal("50100.00").compareTo(summary.closingBalance()));
        assertEquals(0, new BigDecimal("1200.00").compareTo(summary.receivedAmount()));
        assertEquals(0, new BigDecimal("300.00").compareTo(summary.paidAmount()));
        assertEquals(0, new BigDecimal("800.00").compareTo(summary.expenseAmount()));
        assertEquals(4, summary.dayCount());
    }

    @Test
    void rangeSummaryClampsFromToOpeningDate() {
        when(accountMapper.selectDailyFlows(eq(ACCOUNT_ID), any(), any())).thenReturn(List.of());

        PaymentAccountViews.RangeSummary summary = service.rangeSummary(row(),
                LocalDate.of(2025, 12, 1), LocalDate.of(2026, 1, 3));

        assertEquals(OPENING, summary.from());
        assertEquals(3, summary.dayCount());
        assertEquals(0, new BigDecimal("50000.00").compareTo(summary.openingBalance()));
    }

    @Test
    void rangeSummaryRestartsFromSnapshotAnchor() {
        when(closeItemMapper.selectClosedPeriods(ACCOUNT_ID)).thenReturn(List.of(
                new ClosedPeriodRow("JS20261203000001", LocalDate.of(2026, 12, 1), SNAP_END,
                        new BigDecimal("51000.00"))));
        when(accountMapper.selectDailyFlows(eq(ACCOUNT_ID), any(), any())).thenReturn(List.of());

        // 区间在快照之后：日初必须取快照期末 51000，而不是自然累加的 50000
        PaymentAccountViews.RangeSummary summary = service.rangeSummary(row(), SNAP_END.plusDays(1), SNAP_END.plusDays(2));

        assertEquals(0, new BigDecimal("51000.00").compareTo(summary.openingBalance()));
        assertEquals(0, new BigDecimal("51000.00").compareTo(summary.closingBalance()));
    }

    @Test
    void rangeSummaryKeepsLiveClosingWhenRangeEndsOnClosedDay() {
        // 区间末日恰好是已结账末日：区间内一律实时累加、不套锚点，否则 500 的跨期改动会被自己那份快照吞掉
        when(closeItemMapper.selectClosedPeriods(ACCOUNT_ID)).thenReturn(List.of(
                new ClosedPeriodRow("JS20261203000001", LocalDate.of(2026, 12, 1), SNAP_END,
                        new BigDecimal("51000.00"))));
        when(accountMapper.selectDailyFlows(eq(ACCOUNT_ID), any(), any())).thenReturn(List.of(
                new JournalDayRow(SNAP_END.minusDays(1), BigDecimal.ZERO, new BigDecimal("1000.00")),
                new JournalDayRow(SNAP_END.minusDays(1).plusDays(1), BigDecimal.ZERO,
                        new BigDecimal("500.00"))));

        PaymentAccountViews.RangeSummary summary = service.rangeSummary(row(),
                SNAP_END.minusDays(1), SNAP_END);

        // 区间把已结账末日包在里面：末日流水照实算，不套锚点（套了就会吞掉 1000）
        assertEquals(0, new BigDecimal("50000.00").compareTo(summary.openingBalance()));
        assertEquals(0, new BigDecimal("1500.00").compareTo(summary.outflow()));
        assertEquals(0, new BigDecimal("48500.00").compareTo(summary.closingBalance()));
        assertEquals(2, summary.dayCount());
    }

    @Test
    void rangeSummaryTreatsMissingBreakdownAsZero() {
        when(accountMapper.selectDailyFlows(eq(ACCOUNT_ID), any(), any())).thenReturn(List.of());
        when(accountMapper.selectRangeBreakdown(eq(ACCOUNT_ID), any(), any(), any(), any())).thenReturn(List.of());

        PaymentAccountViews.RangeSummary summary = service.rangeSummary(row(), OPENING, OPENING);

        assertEquals(0, BigDecimal.ZERO.compareTo(summary.receivedAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(summary.transferIn()));
        assertEquals(1, summary.dayCount());
    }

    // ---------- 日记账的已结账标记 ----------

    @Test
    void journalMarksClosedDaysAndRestartsFromSnapshot() {
        when(accountMapper.selectRow(ACCOUNT_ID)).thenReturn(row());
        when(closeItemMapper.selectClosedPeriods(ACCOUNT_ID)).thenReturn(List.of(
                new ClosedPeriodRow("JS20261203000001", LocalDate.of(2026, 12, 1), SNAP_END,
                        new BigDecimal("51000.00"))));
        when(accountMapper.selectDailyFlows(eq(ACCOUNT_ID), any(), any())).thenReturn(List.of(
                new JournalDayRow(LocalDate.of(2026, 12, 5), BigDecimal.ZERO, new BigDecimal("400.00"))));

        PaymentAccountViews.Journal journal = service.journal(ACCOUNT_ID, "2026-12-01", "2026-12-05");

        assertTrue(journal.rows().get(0).closed());
        assertTrue(journal.rows().get(2).closed());
        assertFalse(journal.rows().get(3).closed());
        // 快照末日：给出快照期末与差异（快照 51000 − 实时 50000 = 1000，跨期退款为正）
        assertEquals(0, new BigDecimal("51000.00").compareTo(journal.rows().get(2).snapshotClosing()));
        assertEquals(0, new BigDecimal("1000.00").compareTo(journal.rows().get(2).variance()));
        // 次日日初从快照期末重新起算
        assertEquals(0, new BigDecimal("51000.00").compareTo(journal.rows().get(3).opening()));
        assertEquals(0, new BigDecimal("50600.00").compareTo(journal.endBalance()));
        assertEquals(SNAP_END, journal.closedUntil());
        assertEquals(0, new BigDecimal("51000.00").compareTo(journal.snapshotClosing()));
        assertEquals(0, new BigDecimal("1000.00").compareTo(journal.closingVariance()));
    }

    @Test
    void journalWithoutCloseHasNoSnapshot() {
        when(accountMapper.selectRow(ACCOUNT_ID)).thenReturn(row());
        when(accountMapper.selectDailyFlows(eq(ACCOUNT_ID), any(), any())).thenReturn(List.of());

        PaymentAccountViews.Journal journal = service.journal(ACCOUNT_ID, "2026-12-01", "2026-12-02");

        assertFalse(journal.rows().get(0).closed());
        assertNull(journal.rows().get(0).snapshotClosing());
        assertNull(journal.rows().get(0).variance());
        assertNull(journal.closedUntil());
        assertNull(journal.snapshotClosing());
        assertNull(journal.closingVariance());
    }

    // ---------- 截止日 ----------

    @Test
    void closedUntilOfTakesTheLastPeriod() {
        when(closeItemMapper.selectClosedPeriods(ACCOUNT_ID)).thenReturn(List.of(
                new ClosedPeriodRow("JS20261130000001", LocalDate.of(2026, 11, 1),
                        LocalDate.of(2026, 11, 30), new BigDecimal("49500.00")),
                new ClosedPeriodRow("JS20261203000001", LocalDate.of(2026, 12, 1), SNAP_END,
                        new BigDecimal("51000.00"))));

        assertEquals(SNAP_END, service.closedUntilOf(ACCOUNT_ID));
        assertNull(service.closedUntilOf(8L));
    }

    private static PaymentAccountRow row() {
        return new PaymentAccountRow(ACCOUNT_ID, "AC0007", "招商银行基本户", 1, "招商银行上海分行",
                "6225880012345678", "wechat", new BigDecimal("50000.00"), OPENING, 1, 10, null,
                new BigDecimal("300.00"), 1L, new BigDecimal("1200.00"), new BigDecimal("3200.00"),
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("47400.00"));
    }
}
