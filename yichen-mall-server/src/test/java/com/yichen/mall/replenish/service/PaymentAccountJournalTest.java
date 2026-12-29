package com.yichen.mall.replenish.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.dto.PaymentAccountViews;
import com.yichen.mall.replenish.mapper.JournalDayRow;
import com.yichen.mall.replenish.mapper.PaymentAccountMapper;
import com.yichen.mall.replenish.mapper.PaymentAccountRow;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * 资金日记账（M73）：逐日日初/流入/流出/日末累加、无发生额补零行、区间前净流量计入区间期初、
 * 期末等于当前余额（不变量 I1）、from 不早于期初日期、区间上限与日期校验。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentAccountJournalTest {

    private static final long ACCOUNT_ID = 7L;
    private static final LocalDate OPENING = LocalDate.of(2026, 1, 1);
    private static final BigDecimal BALANCE = new BigDecimal("47400.00");

    @Mock
    private PaymentAccountMapper accountMapper;

    @Mock
    private com.yichen.mall.replenish.mapper.AccountCloseItemMapper closeItemMapper;

    private PaymentAccountService service;

    @BeforeEach
    void setUp() {
        service = new PaymentAccountService(accountMapper, closeItemMapper);
        when(accountMapper.selectRow(ACCOUNT_ID)).thenReturn(row());
    }

    @Test
    void journalAccumulatesDayByDayAndSkipsEmptyDays() {
        LocalDate day2 = LocalDate.of(2026, 12, 2);
        LocalDate day4 = LocalDate.of(2026, 12, 4);
        // 12-02 收 1200；12-04 付 300 + 费用 800
        when(accountMapper.selectDailyFlows(eq(ACCOUNT_ID), any(), any())).thenReturn(List.of(
                new JournalDayRow(day2, new BigDecimal("1200.00"), BigDecimal.ZERO),
                new JournalDayRow(day4, BigDecimal.ZERO, new BigDecimal("1100.00"))));

        PaymentAccountViews.Journal journal = service.journal(ACCOUNT_ID, "2026-12-01", "2026-12-04");

        assertEquals(LocalDate.of(2026, 12, 1), journal.from());
        assertEquals(LocalDate.of(2026, 12, 4), journal.to());
        // 期初：账户期初 50000（区间前无流水）
        assertEquals(0, new BigDecimal("50000.00").compareTo(journal.openingBalance()));
        assertEquals(4, journal.rows().size());
        // 12-01 无发生额 → 补零行，日末仍 50000
        assertEquals(0, BigDecimal.ZERO.compareTo(journal.rows().get(0).inflow()));
        assertEquals(0, new BigDecimal("50000.00").compareTo(journal.rows().get(0).closing()));
        // 12-02 流入 1200 → 日末 51200
        assertEquals(0, new BigDecimal("51200.00").compareTo(journal.rows().get(1).closing()));
        // 12-03 无发生额 → 延续 51200
        assertEquals(0, new BigDecimal("51200.00").compareTo(journal.rows().get(2).opening()));
        // 12-04 流出 1100 → 50100
        assertEquals(0, new BigDecimal("50100.00").compareTo(journal.rows().get(3).closing()));
        assertEquals(0, new BigDecimal("1200.00").compareTo(journal.inflowTotal()));
        assertEquals(0, new BigDecimal("1100.00").compareTo(journal.outflowTotal()));
        assertEquals(0, new BigDecimal("100.00").compareTo(journal.netChange()));
    }

    @Test
    void journalCarriesFlowsBeforeRangeIntoOpeningBalance() {
        // 期初日 01-01 有一笔收款 100，区间从 12-01 开始 → 区间期初 = 50000 + 100
        when(accountMapper.selectDailyFlows(eq(ACCOUNT_ID), any(), any())).thenReturn(List.of(
                new JournalDayRow(OPENING, new BigDecimal("100.00"), BigDecimal.ZERO)));

        PaymentAccountViews.Journal journal = service.journal(ACCOUNT_ID, "2026-12-01", "2026-12-02");

        assertEquals(0, new BigDecimal("50100.00").compareTo(journal.openingBalance()));
        assertEquals(0, BigDecimal.ZERO.compareTo(journal.inflowTotal()));
        assertEquals(0, new BigDecimal("50100.00").compareTo(journal.endBalance()));
    }

    @Test
    void journalClampsFromToOpeningDate() {
        when(accountMapper.selectDailyFlows(eq(ACCOUNT_ID), any(), any())).thenReturn(List.of());

        // from 早于期初日期 2026-01-01 → 按期初日期起算
        PaymentAccountViews.Journal journal = service.journal(ACCOUNT_ID, "2025-01-01", "2025-01-03");

        assertEquals(OPENING, journal.from());
    }

    @Test
    void journalRejectsRangeTooLong() {
        // 期初日拉到 2025-01-01，才能造出跨年的长区间（2026 年内最多 365 天）
        when(accountMapper.selectRow(ACCOUNT_ID)).thenReturn(rowWithOpeningDate(LocalDate.of(2025, 1, 1)));

        BizException e = assertThrows(BizException.class,
                () -> service.journal(ACCOUNT_ID, "2025-01-05", "2026-12-31"));
        assertTrue(e.getMessage().contains("日记账区间不能超过 366 天"));
    }

    @Test
    void journalRejectsFromAfterTo() {
        BizException e = assertThrows(BizException.class,
                () -> service.journal(ACCOUNT_ID, "2026-12-05", "2026-12-01"));
        assertTrue(e.getMessage().contains("结束日期不能早于开始日期"));
    }

    @Test
    void journalRejectsBadDate() {
        BizException e = assertThrows(BizException.class,
                () -> service.journal(ACCOUNT_ID, "2026/12/01", null));
        assertTrue(e.getMessage().contains("日期格式不正确"));
    }

    @Test
    void journalRejectsMissingAccount() {
        when(accountMapper.selectRow(99L)).thenReturn(null);
        assertThrows(BizException.class, () -> service.journal(99L, null, null));
    }

    @Test
    void journalDefaultsToLastThirtyDays() {
        // 区间前的净流出（01-01 付 2600）计入区间期初：50000 − 2600 = 47400 = 账户当前余额
        when(accountMapper.selectDailyFlows(eq(ACCOUNT_ID), any(), any())).thenReturn(List.of(
                new JournalDayRow(OPENING, BigDecimal.ZERO, new BigDecimal("2600.00"))));

        PaymentAccountViews.Journal journal = service.journal(ACCOUNT_ID, null, null);

        assertEquals(LocalDate.now(), journal.to());
        assertEquals(LocalDate.now().minusDays(29), journal.from());
        assertEquals(30, journal.rows().size());
        // 期末等于账户当前余额（区间覆盖到今天且无流水）
        assertEquals(0, BALANCE.compareTo(journal.endBalance()));
    }

    @Test
    void channelBindingResolvesEnabledAccountOnly() {
        when(accountMapper.selectByChannel("alipay"))
                .thenReturn(new com.yichen.mall.replenish.mapper.AccountChannelRow(ACCOUNT_ID, "支付宝企业号"));
        when(accountMapper.selectByChannel("wechat")).thenReturn(null);

        PaymentAccountService.AccountChannelBinding binding = service.resolveByChannel(" Alipay ");
        assertEquals(ACCOUNT_ID, binding.accountId());
        assertEquals("支付宝企业号", binding.accountName());
        assertEquals(null, service.resolveByChannel("wechat"));
        assertEquals(null, service.resolveByChannel("  "));
    }

    private static PaymentAccountRow rowWithOpeningDate(LocalDate openingDate) {
        return new PaymentAccountRow(ACCOUNT_ID, "AC0007", "招商银行基本户", 1, "招商银行上海分行",
                "6225880012345678", "wechat", new BigDecimal("50000.00"), openingDate, 1, 10, null,
                new BigDecimal("300.00"), 1L, new BigDecimal("1200.00"), new BigDecimal("3200.00"),
                BigDecimal.ZERO, BigDecimal.ZERO, BALANCE);
    }

    private static PaymentAccountRow row() {
        return new PaymentAccountRow(ACCOUNT_ID, "AC0007", "招商银行基本户", 1, "招商银行上海分行",
                "6225880012345678", "wechat", new BigDecimal("50000.00"), OPENING, 1, 10, null,
                new BigDecimal("300.00"), 1L, new BigDecimal("1200.00"), new BigDecimal("3200.00"),
                BigDecimal.ZERO, BigDecimal.ZERO, BALANCE);
    }
}
