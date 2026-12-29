package com.yichen.mall.replenish.service;

import com.yichen.mall.replenish.dto.PaymentAccountViews;
import com.yichen.mall.replenish.mapper.AccountFlowRow;
import com.yichen.mall.replenish.mapper.JournalDayRow;
import com.yichen.mall.replenish.mapper.PaymentAccountMapper;
import com.yichen.mall.replenish.mapper.PaymentAccountRow;
import com.yichen.mall.replenish.mapper.PaymentAccountTotalsRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 账户侧六来源（M74）：余额与流水列带上转入/转出、来源过滤认 4 转账、流水行文案、
 * 日记账两支（转入算流入、转出算流出）、KPI 净流量含转账、全店余额合计不受搬钱影响。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentAccountTransferTest {

    private static final long ACCOUNT_ID = 7L;
    private static final LocalDate OPENING = LocalDate.of(2026, 1, 1);

    @Mock
    private PaymentAccountMapper accountMapper;

    @Mock
    private com.yichen.mall.replenish.mapper.AccountCloseItemMapper closeItemMapper;

    private PaymentAccountService service;

    @BeforeEach
    void setUp() {
        service = new PaymentAccountService(accountMapper, closeItemMapper);
        when(accountMapper.selectRow(ACCOUNT_ID)).thenReturn(row("75000.00", "35000.00", "10000.00"));
    }

    // ---------- 账户行 ----------

    @Test
    void detailExposesTransferSumsAndSixSourceBalance() {
        PaymentAccountViews.Detail detail = service.detail(ACCOUNT_ID);

        assertEquals(0, new BigDecimal("35000.00").compareTo(detail.account().transferInAmount()));
        assertEquals(0, new BigDecimal("10000.00").compareTo(detail.account().transferOutAmount()));
        assertEquals(0, new BigDecimal("75000.00").compareTo(detail.account().balance()));
    }

    // ---------- 流水 ----------

    @Test
    void flowsAllowsTransferSourceAndReturnsBothTotals() {
        service.flows(ACCOUNT_ID, null, null, "4", 1, 20);

        verify(accountMapper).selectFlows(eq(ACCOUNT_ID), any(), any(), eq(AccountFlowRow.SOURCE_TRANSFER),
                eq(0L), eq(20L));

        PaymentAccountViews.FlowList list = service.flows(ACCOUNT_ID, null, null, "4", 1, 20);
        assertEquals(0, new BigDecimal("35000.00").compareTo(list.transferInTotal()));
        assertEquals(0, new BigDecimal("10000.00").compareTo(list.transferOutTotal()));
    }

    @Test
    void flowsFallsBackUnknownSourceToNoFilter() {
        service.flows(ACCOUNT_ID, null, null, "9", 1, 20);

        verify(accountMapper).selectFlows(eq(ACCOUNT_ID), any(), any(), isNull(), eq(0L), eq(20L));
    }

    @Test
    void transferFlowRowRendersAccountTransferLabels() {
        AccountFlowRow flowRow = new AccountFlowRow(AccountFlowRow.SOURCE_TRANSFER, 21L,
                "ZZ20261229000001", LocalDateTime.now(), AccountFlowRow.DIRECTION_OUT,
                new BigDecimal("30000.00"), 8L, "招商银行基本户", null, null, 0, null, null,
                "微信零钱", "微信提现", 0L);
        when(accountMapper.selectFlows(anyLong(), any(), any(), any(), anyLong(), anyLong())).thenReturn(List.of(flowRow));

        PaymentAccountViews.FlowList list = service.flows(ACCOUNT_ID, null, null, null, 1, 20);
        PaymentAccountViews.Flow flow = list.rows().get(0);

        assertEquals("账户调拨", flow.sourceLabel());
        assertNull(flow.methodLabel());
        assertEquals("流出", flow.directionLabel());
        assertEquals("招商银行基本户", flow.partyName());
        assertEquals(0, new BigDecimal("30000.00").compareTo(flow.amount()));
    }

    // ---------- 日记账 ----------

    @Test
    void journalCountsTransferInAsInflowAndTransferOutAsOutflow() {
        LocalDate today = LocalDate.now();
        when(accountMapper.selectRow(ACCOUNT_ID)).thenReturn(row("95000.00", "35000.00", "10000.00"));
        // 期初日之后的 2026-01-02 有一笔净流入 10000（计入区间期初），今天有转入 40000 + 转出 5000
        when(accountMapper.selectDailyFlows(eq(ACCOUNT_ID), any(), any())).thenReturn(List.of(
                new JournalDayRow(LocalDate.of(2026, 1, 2), new BigDecimal("10000.00"), BigDecimal.ZERO),
                new JournalDayRow(today, new BigDecimal("40000.00"), new BigDecimal("5000.00"))));

        PaymentAccountViews.Journal journal = service.journal(ACCOUNT_ID, null, null);

        PaymentAccountViews.JournalDay day = journal.rows().get(journal.rows().size() - 1);
        assertEquals(0, new BigDecimal("40000.00").compareTo(day.inflow()));
        assertEquals(0, new BigDecimal("5000.00").compareTo(day.outflow()));
        assertEquals(0, new BigDecimal("60000.00").compareTo(day.opening()));
        assertEquals(0, new BigDecimal("95000.00").compareTo(day.closing()));
        // 不变量 I1：区间期末 = 账户当前余额（六来源，含转账）
        assertEquals(0, journal.endBalance().compareTo(new BigDecimal("95000.00")));
        assertEquals(0, journal.inflowTotal().subtract(journal.outflowTotal()).compareTo(journal.netChange()));
    }

    // ---------- 全店 KPI ----------

    @Test
    void listNetFlowAddsTransferInAndSubtractsTransferOut() {
        when(accountMapper.countRows(any(), any())).thenReturn(1L);
        when(accountMapper.selectRows(any(), any(), anyLong(), anyLong())).thenReturn(List.of(
                row("75000.00", "35000.00", "10000.00")));
        when(accountMapper.selectTotals()).thenReturn(new PaymentAccountTotalsRow(1L, 1L,
                new BigDecimal("75000.00"), new BigDecimal("300.00"), new BigDecimal("300.00"),
                new BigDecimal("1200.00"), new BigDecimal("3200.00"), new BigDecimal("1200.00")));
        when(accountMapper.selectWindowPaid(any(), any())).thenReturn(new BigDecimal("600.00"));
        when(accountMapper.selectWindowReceived(any(), any())).thenReturn(new BigDecimal("1200.00"));
        when(accountMapper.selectWindowExpense(any(), any())).thenReturn(new BigDecimal("3200.00"));
        when(accountMapper.selectWindowTransferIn(any(), any())).thenReturn(new BigDecimal("30000.00"));
        when(accountMapper.selectWindowTransferOut(any(), any())).thenReturn(new BigDecimal("30000.00"));

        PaymentAccountViews.ListView view = service.list("30", null, null, 1, 20);
        PaymentAccountViews.Totals kpi = view.totals();

        assertEquals(0, new BigDecimal("30000.00").compareTo(kpi.windowTransferIn()));
        assertEquals(0, new BigDecimal("30000.00").compareTo(kpi.windowTransferOut()));
        // 净流量 = 1200 + 30000 − 600 − 3200 − 30000 = −2600：搬钱对净流量零贡献
        assertEquals(0, new BigDecimal("-2600.00").compareTo(kpi.windowNet()));
        // 余额合计不受搬钱影响：与账户行现算余额一致
        assertEquals(0, new BigDecimal("75000.00").compareTo(kpi.balanceTotal()));
        assertTrue(kpi.windowTransferIn().compareTo(BigDecimal.ZERO) > 0);
    }

    // ---------- 造数 ----------

    private static PaymentAccountRow row(String balance, String transferIn, String transferOut) {
        return new PaymentAccountRow(ACCOUNT_ID, "AC0001", "招商银行基本户", 1, "招商银行上海分行",
                "6225880000123456", "wechat", new BigDecimal("50000.00"), OPENING, 1, 10, null,
                new BigDecimal("300.00"), 1L, new BigDecimal("1200.00"), new BigDecimal("3200.00"),
                new BigDecimal(transferIn), new BigDecimal(transferOut), new BigDecimal(balance));
    }
}
