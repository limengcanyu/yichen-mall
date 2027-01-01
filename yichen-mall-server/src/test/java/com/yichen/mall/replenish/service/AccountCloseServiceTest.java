package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.replenish.dto.AccountCloseRequests;
import com.yichen.mall.replenish.dto.AccountCloseViews;
import com.yichen.mall.replenish.dto.PaymentAccountViews;
import com.yichen.mall.replenish.entity.AccountClose;
import com.yichen.mall.replenish.entity.AccountCloseItem;
import com.yichen.mall.replenish.entity.PaymentAccount;
import com.yichen.mall.replenish.mapper.AccountCloseItemMapper;
import com.yichen.mall.replenish.mapper.AccountCloseItemRow;
import com.yichen.mall.replenish.mapper.AccountCloseMapper;
import com.yichen.mall.replenish.mapper.AccountCloseRow;
import com.yichen.mall.replenish.mapper.ClosedPeriodRow;
import com.yichen.mall.replenish.mapper.PaymentAccountMapper;
import com.yichen.mall.replenish.mapper.PaymentAccountRow;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 资金结账（M75）：区间校验（倒挂 / 未来 / 超 366 天）、逐账户重叠预检、全部账户回落、
 * 显式账户缺失与全停用、快照五数取自 rangeSummary、详情差异、反结账的原因/更晚批次/幂等、
 * 导出 16 列带 BOM（M84 加预付支出列）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AccountCloseServiceTest {

    private static final long CLOSE_ID = 11L;
    private static final long ACCOUNT_A = 7L;
    private static final long ACCOUNT_B = 8L;
    private static final LocalDate FROM = LocalDate.of(2026, 12, 1);
    /** 截止日取「昨天」：结账不许结未来，用例本身不该撞这条校验。 */
    private static final LocalDate TO = LocalDate.now().minusDays(1);

    @Mock
    private AccountCloseMapper closeMapper;

    @Mock
    private AccountCloseItemMapper itemMapper;

    @Mock
    private PaymentAccountMapper accountMapper;

    @Mock
    private PaymentAccountService accountService;

    private AccountCloseService service;

    /** LambdaUpdateWrapper 需要实体元数据缓存；纯单测无 Spring 容器，手动初始化。 */
    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, AccountClose.class);
        TableInfoHelper.initTableInfo(assistant, AccountCloseItem.class);
    }

    @BeforeEach
    void setUp() {
        service = new AccountCloseService(closeMapper, itemMapper, accountMapper, accountService,
                new CsvCodec());
        AtomicReference<AccountClose> inserted = new AtomicReference<>();
        doAnswer(inv -> {
            AccountClose entity = inv.getArgument(0);
            entity.setId(CLOSE_ID);
            inserted.set(entity);
            return 1;
        }).when(closeMapper).insert(any(AccountClose.class));
        when(closeMapper.selectById(CLOSE_ID)).thenAnswer(inv -> inserted.get() == null
                ? close(AccountClose.STATUS_CLOSED) : inserted.get());
        when(accountService.rangeSummary(any(PaymentAccountRow.class), any(), any()))
                .thenReturn(new PaymentAccountViews.RangeSummary(ACCOUNT_A, FROM, TO,
                        new BigDecimal("50000.00"), new BigDecimal("1200.00"), new BigDecimal("3800.00"),
                        new BigDecimal("47400.00"), new BigDecimal("1200.00"), new BigDecimal("300.00"),
                        new BigDecimal("800.00"), new BigDecimal("30000.00"), new BigDecimal("27000.00"), 31));
    }

    // ---------- 建批次：区间与账户 ----------

    @Test
    void createRejectsReversedRange() {
        BizException e = assertThrows(BizException.class,
                () -> service.create(save(null, TO, FROM), "admin"));
        assertTrue(e.getMessage().contains("结束日期不能早于开始日期"));
    }

    @Test
    void createRejectsFuturePeriod() {
        BizException e = assertThrows(BizException.class,
                () -> service.create(save(null, FROM, LocalDate.now().plusDays(1)), "admin"));
        assertTrue(e.getMessage().contains("不能结未来的账"));
    }

    @Test
    void createRejectsRangeLongerThan366Days() {
        LocalDate today = LocalDate.now();
        BizException e = assertThrows(BizException.class,
                () -> service.create(save(null, today.minusDays(366), today), "admin"));
        assertTrue(e.getMessage().contains("结账区间不能超过 366 天"));
    }

    @Test
    void createRejectsOverlappingPeriodPerAccount() {
        when(accountMapper.selectList(any())).thenReturn(List.of(account(ACCOUNT_A, "招商银行基本户",
                PaymentAccount.STATUS_ENABLED)));
        when(itemMapper.selectOverlap(eq(ACCOUNT_A), any(), any()))
                .thenReturn(new ClosedPeriodRow("JS20261201000001", FROM, TO, new BigDecimal("1.00")));

        BizException e = assertThrows(BizException.class, () -> service.create(save(null, FROM, TO), "admin"));
        assertTrue(e.getMessage().contains("账户「招商银行基本户」"));
        assertTrue(e.getMessage().contains("同一区间不能重复结账"));
        verify(closeMapper, never()).insert(any(AccountClose.class));
    }

    @Test
    void createFallsBackToAllEnabledAccountsAndWritesSnapshots() {
        when(accountMapper.selectList(any())).thenReturn(List.of(
                account(ACCOUNT_A, "招商银行基本户", PaymentAccount.STATUS_ENABLED),
                account(ACCOUNT_B, "现金备用金", PaymentAccount.STATUS_ENABLED)));
        when(accountMapper.selectRow(anyLong())).thenAnswer(inv ->
                accountRow(inv.getArgument(0)));
        LocalDate today = LocalDate.now();
        when(itemMapper.selectItems(CLOSE_ID)).thenReturn(List.of(
                itemRow(ACCOUNT_A, "招商银行基本户"), itemRow(ACCOUNT_B, "现金备用金")));

        AccountCloseViews.Detail detail = service.create(save(null, today.minusDays(9), today), "admin");

        assertEquals(AccountClose.SCOPE_ALL, detail.close().scope());
        assertEquals(2, detail.close().accountCount());
        assertEquals("全部账户", detail.close().scopeLabel());
        assertEquals(2, detail.items().size());
        // 快照五数来自 rangeSummary，不是服务自己再算一遍
        assertEquals(0, new BigDecimal("47400.00").compareTo(detail.items().get(0).closingBalance()));
        assertEquals(0, new BigDecimal("1200.00").compareTo(detail.items().get(0).receivedAmount()));
        assertEquals(31, detail.items().get(0).dayCount());
        verify(itemMapper, org.mockito.Mockito.times(2)).insert(any(AccountCloseItem.class));
    }

    @Test
    void createRejectsMissingExplicitAccount() {
        when(accountMapper.selectById(99L)).thenReturn(null);
        BizException e = assertThrows(BizException.class,
                () -> service.create(save(List.of(99L), FROM, TO), "admin"));
        assertTrue(e.getMessage().contains("所选账户不存在"));
    }

    @Test
    void createRejectsExplicitAccountsAllDisabled() {
        when(accountMapper.selectById(ACCOUNT_A)).thenReturn(account(ACCOUNT_A, "招商银行基本户",
                PaymentAccount.STATUS_DISABLED));
        BizException e = assertThrows(BizException.class,
                () -> service.create(save(List.of(ACCOUNT_A), FROM, TO), "admin"));
        assertTrue(e.getMessage().contains("所选账户都已停用"));
    }

    @Test
    void createAllowsExplicitDisabledAccountWhenAnotherIsEnabled() {
        when(accountMapper.selectById(ACCOUNT_A)).thenReturn(account(ACCOUNT_A, "招商银行基本户",
                PaymentAccount.STATUS_ENABLED));
        when(accountMapper.selectById(ACCOUNT_B)).thenReturn(account(ACCOUNT_B, "现金备用金",
                PaymentAccount.STATUS_DISABLED));
        when(accountMapper.selectRow(anyLong())).thenAnswer(inv -> accountRow(inv.getArgument(0)));
        when(itemMapper.selectItems(CLOSE_ID)).thenReturn(List.of());

        AccountCloseViews.Detail detail = service.create(save(List.of(ACCOUNT_A, ACCOUNT_B), FROM, TO), "admin");

        assertEquals(AccountClose.SCOPE_SINGLE, detail.close().scope());
        assertEquals(2, detail.close().accountCount());
        assertEquals("指定账户", detail.close().scopeLabel());
    }

    // ---------- 详情 ----------

    @Test
    void detailComputesLiveClosingAndVariance() {
        when(closeMapper.selectById(CLOSE_ID)).thenReturn(close(AccountClose.STATUS_CLOSED));
        when(itemMapper.selectItems(CLOSE_ID)).thenReturn(List.of(itemRow(ACCOUNT_A, "招商银行基本户")));
        when(accountMapper.selectRow(ACCOUNT_A)).thenReturn(accountRow(ACCOUNT_A));
        when(accountService.rangeSummary(any(PaymentAccountRow.class), any(), any()))
                .thenReturn(new PaymentAccountViews.RangeSummary(ACCOUNT_A, FROM, TO,
                        new BigDecimal("50000.00"), BigDecimal.ZERO, BigDecimal.ZERO,
                        new BigDecimal("47000.00"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                        BigDecimal.ZERO, BigDecimal.ZERO, 31));

        AccountCloseViews.Detail detail = service.detail(CLOSE_ID);

        AccountCloseViews.Item item = detail.items().get(0);
        assertEquals(0, new BigDecimal("47400.00").compareTo(item.closingBalance()));
        assertEquals(0, new BigDecimal("47000.00").compareTo(item.liveClosing()));
        assertEquals(0, new BigDecimal("400.00").compareTo(item.variance()));
    }

    @Test
    void detailGivesNullLiveWhenAccountDeleted() {
        when(closeMapper.selectById(CLOSE_ID)).thenReturn(close(AccountClose.STATUS_CLOSED));
        when(itemMapper.selectItems(CLOSE_ID)).thenReturn(List.of(itemRow(ACCOUNT_A, "已删账户")));
        when(accountMapper.selectRow(ACCOUNT_A)).thenReturn(null);

        AccountCloseViews.Item item = service.detail(CLOSE_ID).items().get(0);

        assertNull(item.liveClosing());
        assertNull(item.variance());
        assertEquals("已删账户", item.accountName());
    }

    @Test
    void detailRejectsMissingClose() {
        when(closeMapper.selectById(999L)).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> service.detail(999L));
        assertTrue(e.getMessage().contains("结账批次不存在"));
    }

    // ---------- 反结账 ----------

    @Test
    void reopenRequiresReason() {
        when(closeMapper.selectById(CLOSE_ID)).thenReturn(close(AccountClose.STATUS_CLOSED));
        BizException e = assertThrows(BizException.class,
                () -> service.reopen(CLOSE_ID, new AccountCloseRequests.Reopen("  "), "admin"));
        assertTrue(e.getMessage().contains("请填写反结账原因"));
    }

    @Test
    void reopenRejectsWhenLaterPeriodStillClosed() {
        when(closeMapper.selectById(CLOSE_ID)).thenReturn(close(AccountClose.STATUS_CLOSED));
        when(itemMapper.selectItems(CLOSE_ID)).thenReturn(List.of(itemRow(ACCOUNT_A, "招商银行基本户")));
        when(accountMapper.selectRow(ACCOUNT_A)).thenReturn(accountRow(ACCOUNT_A));
        when(itemMapper.selectLaterClosed(eq(ACCOUNT_A), any()))
                .thenReturn(new ClosedPeriodRow("JS20270101000001", LocalDate.of(2027, 1, 1),
                        LocalDate.of(2027, 1, 31), BigDecimal.ZERO));

        BizException e = assertThrows(BizException.class,
                () -> service.reopen(CLOSE_ID, new AccountCloseRequests.Reopen("记错了"), "admin"));
        assertTrue(e.getMessage().contains("还有已结账区间"));
        verify(closeMapper, never()).update(any(), any());
    }

    @Test
    void reopenIsIdempotentWhenAlreadyReopened() {
        when(closeMapper.selectById(CLOSE_ID)).thenReturn(close(AccountClose.STATUS_REOPENED));
        when(itemMapper.selectItems(CLOSE_ID)).thenReturn(List.of());

        AccountCloseViews.Detail detail = service.reopen(CLOSE_ID,
                new AccountCloseRequests.Reopen("再点一次"), "admin");

        assertEquals("已重开", detail.close().statusLabel());
        verify(closeMapper, never()).update(any(), any());
    }

    @Test
    void reopenWritesStatusReasonAndOperator() {
        when(closeMapper.selectById(CLOSE_ID)).thenReturn(close(AccountClose.STATUS_CLOSED));
        when(itemMapper.selectItems(CLOSE_ID)).thenReturn(List.of(itemRow(ACCOUNT_A, "招商银行基本户")));
        when(accountMapper.selectRow(ACCOUNT_A)).thenReturn(accountRow(ACCOUNT_A));
        when(itemMapper.selectLaterClosed(eq(ACCOUNT_A), any())).thenReturn(null);
        when(closeMapper.update(any(), any())).thenReturn(1);

        service.reopen(CLOSE_ID, new AccountCloseRequests.Reopen("有一笔付款记错了日期"), "admin");

        verify(closeMapper).update(any(), any());
    }

    // ---------- 列表与导出 ----------

    @Test
    void listAssemblesKpiAndLatestVariance() {
        when(closeMapper.countRows(any(), any(), any(), any())).thenReturn(1L);
        when(closeMapper.selectRows(any(), any(), any(), any(), anyLong(), anyLong()))
                .thenReturn(List.of(closeRow(AccountClose.STATUS_CLOSED)));
        when(closeMapper.selectLatestClosed()).thenReturn(closeRow(AccountClose.STATUS_CLOSED));
        when(closeMapper.countByStatus(AccountClose.STATUS_CLOSED)).thenReturn(1L);
        when(closeMapper.countByStatus(AccountClose.STATUS_REOPENED)).thenReturn(0L);
        when(closeMapper.selectClosedUntil()).thenReturn(TO);
        when(itemMapper.selectItems(CLOSE_ID)).thenReturn(List.of(itemRow(ACCOUNT_A, "招商银行基本户")));
        when(accountMapper.selectRow(ACCOUNT_A)).thenReturn(accountRow(ACCOUNT_A));
        when(accountService.rangeSummary(any(PaymentAccountRow.class), any(), any()))
                .thenReturn(new PaymentAccountViews.RangeSummary(ACCOUNT_A, FROM, TO,
                        new BigDecimal("50000.00"), BigDecimal.ZERO, BigDecimal.ZERO,
                        new BigDecimal("47350.00"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                        BigDecimal.ZERO, BigDecimal.ZERO, 31));

        AccountCloseViews.ListView view = service.list(null, null, null, null, 1, 20);

        assertEquals(1L, view.totals().closedCount());
        assertEquals(0L, view.totals().reopenedCount());
        assertEquals(TO, view.totals().closedUntil());
        assertEquals("JS20261229000001", view.totals().latestCloseNo());
        // 快照 47400 − 实时 47350 = 50（跨期退款）
        assertEquals(0, new BigDecimal("50.00").compareTo(view.totals().latestVariance()));
        assertEquals(1, view.rows().size());
    }

    @Test
    void exportWritesBomAndSixteenColumns() {
        when(closeMapper.selectById(CLOSE_ID)).thenReturn(close(AccountClose.STATUS_CLOSED));
        when(itemMapper.selectItems(CLOSE_ID)).thenReturn(List.of(itemRow(ACCOUNT_A, "招商银行基本户")));
        when(accountMapper.selectRow(ACCOUNT_A)).thenReturn(accountRow(ACCOUNT_A));

        String csv = new String(service.export(CLOSE_ID), StandardCharsets.UTF_8);

        assertTrue(csv.startsWith(CsvCodec.BOM));
        String header = csv.substring(1).split("\n", 2)[0];
        assertEquals(17, header.split(",").length);
        assertTrue(header.contains("closingBalance"));
        assertTrue(header.contains("prepaidAmount"));
        assertTrue(header.contains("prepaidRefundAmount"));
        assertTrue(csv.contains("JS20261229000001"));
    }

    // ---------- 造数 ----------

    private static AccountCloseRequests.Save save(List<Long> ids, LocalDate from, LocalDate to) {
        return new AccountCloseRequests.Save(ids, from, to, "测试");
    }

    private static PaymentAccount account(long id, String name, int status) {
        PaymentAccount account = new PaymentAccount();
        account.setId(id);
        account.setName(name);
        account.setStatus(status);
        account.setSortNo(10);
        return account;
    }

    private static PaymentAccountRow accountRow(long id) {
        return new PaymentAccountRow(id, "AC" + id, "账户" + id, PaymentAccount.TYPE_BANK, null, null, null,
                new BigDecimal("50000.00"), LocalDate.of(2026, 1, 1), PaymentAccount.STATUS_ENABLED, 10, null,
                BigDecimal.ZERO, 0L, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                new BigDecimal("47400.00"));
    }

    private static AccountCloseItemRow itemRow(long accountId, String name) {
        return new AccountCloseItemRow(1L, accountId, "AC" + accountId, name,
                new BigDecimal("50000.00"), new BigDecimal("1200.00"), new BigDecimal("3800.00"),
                new BigDecimal("47400.00"), new BigDecimal("300.00"), new BigDecimal("1200.00"),
                new BigDecimal("800.00"), new BigDecimal("30000.00"), new BigDecimal("27000.00"), 31);
    }

    private static AccountClose close(int status) {
        AccountClose close = new AccountClose();
        close.setId(CLOSE_ID);
        close.setCloseNo("JS20261229000001");
        close.setPeriodFrom(FROM);
        close.setPeriodTo(TO);
        close.setScope(AccountClose.SCOPE_ALL);
        close.setAccountCount(1);
        close.setStatus(status);
        close.setCreatedBy("admin");
        close.setCreatedAt(LocalDateTime.of(2026, 12, 29, 18, 0));
        close.setRemark("12 月账");
        return close;
    }

    private static AccountCloseRow closeRow(int status) {
        return new AccountCloseRow(CLOSE_ID, "JS20261229000001", FROM, TO, AccountClose.SCOPE_ALL, 1, status,
                "admin", LocalDateTime.of(2026, 12, 29, 18, 0), null, null, null, "12 月账");
    }
}
