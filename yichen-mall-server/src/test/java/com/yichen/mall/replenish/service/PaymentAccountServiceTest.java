package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.dto.PaymentAccountRequests;
import com.yichen.mall.replenish.dto.PaymentAccountViews;
import com.yichen.mall.replenish.entity.PaymentAccount;
import com.yichen.mall.replenish.mapper.AccountFlowRow;
import com.yichen.mall.replenish.mapper.PaymentAccountMapper;
import com.yichen.mall.replenish.mapper.PaymentAccountRow;
import com.yichen.mall.replenish.mapper.PaymentAccountTotalsRow;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 资金账户（M72）：编码先插后回写与自动号段占用、名称唯一、银行必填开户行、
 * 两位小数不四舍五入、期初日期不晚于今天、可空字段清空、停用不可选、日期解析与区间校验、脱敏。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentAccountServiceTest {

    private static final long ACCOUNT_ID = 7L;

    @Mock
    private PaymentAccountMapper accountMapper;

    @Mock
    private com.yichen.mall.replenish.mapper.AccountCloseItemMapper closeItemMapper;

    private PaymentAccountService service;

    /** LambdaQueryWrapper / LambdaUpdateWrapper 需要实体元数据缓存；纯单测无 Spring 容器，手动初始化。 */
    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, PaymentAccount.class);
    }

    @BeforeEach
    void setUp() {
        service = new PaymentAccountService(accountMapper, closeItemMapper);
        when(accountMapper.selectCount(any())).thenReturn(0L);
        when(accountMapper.insert(any(PaymentAccount.class))).thenAnswer(inv -> {
            inv.<PaymentAccount>getArgument(0).setId(ACCOUNT_ID);
            return 1;
        });
        when(accountMapper.selectRow(ACCOUNT_ID)).thenReturn(row("AC0007", "招商银行基本户",
                PaymentAccount.TYPE_BANK, new BigDecimal("50000.00"), new BigDecimal("300.00"),
                new BigDecimal("49700.00")));
    }

    // ---------- 新建 ----------

    @Test
    void createBackfillsAutoCodeFromId() {
        PaymentAccountViews.Row created = service.create(save(null, "招商银行基本户",
                PaymentAccount.TYPE_BANK, "招商银行上海分行", "6225880012345678",
                "50000.00", LocalDate.of(2026, 1, 1)));

        ArgumentCaptor<PaymentAccount> captor = ArgumentCaptor.forClass(PaymentAccount.class);
        verify(accountMapper).insert(captor.capture());
        assertNull(captor.getValue().getCode());
        verify(accountMapper).backfillCode(ACCOUNT_ID, "AC0007");
        assertEquals("AC0007", created.code());
        assertEquals("**** 5678", created.accountNoMasked());
    }

    @Test
    void createKeepsManualCodeAndDoesNotBackfill() {
        when(accountMapper.selectRow(ACCOUNT_ID)).thenReturn(row("ZB-1", "招行备用",
                PaymentAccount.TYPE_BANK, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));

        PaymentAccountViews.Row created = service.create(save("zb-1", "招行备用",
                PaymentAccount.TYPE_BANK, "招行", null, null, null));

        ArgumentCaptor<PaymentAccount> captor = ArgumentCaptor.forClass(PaymentAccount.class);
        verify(accountMapper).insert(captor.capture());
        assertEquals("ZB-1", captor.getValue().getCode());
        verify(accountMapper, never()).backfillCode(anyLong(), any());
        assertEquals("ZB-1", created.code());
    }

    @Test
    void createRejectsManualCodeInAutoSegment() {
        BizException e = assertThrows(BizException.class, () -> service.create(save("ac0009", "招行备用",
                PaymentAccount.TYPE_BANK, "招行", null, null, null)));
        assertTrue(e.getMessage().contains("自动号段"));
        verify(accountMapper, never()).insert(any(PaymentAccount.class));
    }

    @Test
    void createRejectsDuplicateManualCode() {
        when(accountMapper.selectCount(any())).thenReturn(0L, 1L);
        BizException e = assertThrows(BizException.class, () -> service.create(save("ZB-1", "招行备用",
                PaymentAccount.TYPE_BANK, "招行", null, null, null)));
        assertTrue(e.getMessage().contains("账户编码已存在"));
    }

    @Test
    void createRejectsDuplicateName() {
        when(accountMapper.selectCount(any())).thenReturn(1L);
        BizException e = assertThrows(BizException.class, () -> service.create(save(null, "现金备用金",
                PaymentAccount.TYPE_CASH, null, null, null, null)));
        assertTrue(e.getMessage().contains("账户名称已存在"));
        verify(accountMapper, never()).insert(any(PaymentAccount.class));
    }

    @Test
    void createRejectsBlankName() {
        BizException e = assertThrows(BizException.class, () -> service.create(save(null, "   ",
                PaymentAccount.TYPE_CASH, null, null, null, null)));
        assertTrue(e.getMessage().contains("请填写账户名称"));
    }

    @Test
    void createRequiresBankNameForBankType() {
        BizException e = assertThrows(BizException.class, () -> service.create(save(null, "招行基本户",
                PaymentAccount.TYPE_BANK, "  ", null, null, null)));
        assertTrue(e.getMessage().contains("请填写开户行"));
    }

    @Test
    void createDropsBankNameForCashType() {
        service.create(save(null, "现金备用金", PaymentAccount.TYPE_CASH, "招行上海", null, "2000.00", null));

        ArgumentCaptor<PaymentAccount> captor = ArgumentCaptor.forClass(PaymentAccount.class);
        verify(accountMapper).insert(captor.capture());
        assertNull(captor.getValue().getBankName());
        assertEquals(new BigDecimal("2000.00"), captor.getValue().getOpeningBalance());
    }

    @Test
    void createRejectsThreeDecimals() {
        BizException e = assertThrows(BizException.class, () -> service.create(save(null, "现金备用金",
                PaymentAccount.TYPE_CASH, null, null, "1.234", null)));
        assertTrue(e.getMessage().contains("最多两位小数"));
    }

    @Test
    void createAcceptsNegativeOpeningBalance() {
        service.create(save(null, "现金备用金", PaymentAccount.TYPE_CASH, null, null, "-12.50", null));

        ArgumentCaptor<PaymentAccount> captor = ArgumentCaptor.forClass(PaymentAccount.class);
        verify(accountMapper).insert(captor.capture());
        assertEquals(0, new BigDecimal("-12.50").compareTo(captor.getValue().getOpeningBalance()));
    }

    @Test
    void createRejectsFutureOpeningDate() {
        BizException e = assertThrows(BizException.class, () -> service.create(save(null, "现金备用金",
                PaymentAccount.TYPE_CASH, null, null, null, LocalDate.now().plusDays(1))));
        assertTrue(e.getMessage().contains("不能晚于今天"));
    }

    // ---------- 编辑 ----------

    @Test
    void updateRejectsMissingAccount() {
        when(accountMapper.selectById(99L)).thenReturn(null);
        BizException e = assertThrows(BizException.class,
                () -> service.update(99L, save(null, "现金", PaymentAccount.TYPE_CASH, null, null, null, null)));
        assertTrue(e.getMessage().contains("不存在"));
    }

    @Test
    void updateIgnoresCodeAndClearsNullableFields() {
        PaymentAccount existing = new PaymentAccount();
        existing.setId(ACCOUNT_ID);
        when(accountMapper.selectById(ACCOUNT_ID)).thenReturn(existing);
        when(accountMapper.selectRow(ACCOUNT_ID)).thenReturn(row("AC0007", "现金备用金",
                PaymentAccount.TYPE_CASH, new BigDecimal("2000.00"), BigDecimal.ZERO, new BigDecimal("2000.00")));

        service.update(ACCOUNT_ID, save("AC0007", "现金备用金", PaymentAccount.TYPE_CASH, null, null,
                "2000.00", null));

        ArgumentCaptor<Wrapper<PaymentAccount>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(accountMapper).update(eq(null), captor.capture());
        String setSql = captor.getValue().getSqlSet();
        // 可空字段必须走 set()：updateById 会跳过 null，清空开户行/账号写不进去
        assertTrue(setSql.contains("bank_name"), setSql);
        assertTrue(setSql.contains("account_no"), setSql);
        assertTrue(setSql.contains("opening_date"), setSql);
        // 编码不可改：只判断独立的 code 段，不能被 channel_code 误伤
        assertTrue(!setSql.contains("code=") || !setSql.matches("(?s).*(^|,\\s*)code=.*"), setSql);
    }

    @Test
    void updateRejectsDuplicateNameOfAnotherAccount() {
        PaymentAccount existing = new PaymentAccount();
        existing.setId(ACCOUNT_ID);
        when(accountMapper.selectById(ACCOUNT_ID)).thenReturn(existing);
        when(accountMapper.selectCount(any())).thenReturn(1L);
        BizException e = assertThrows(BizException.class, () -> service.update(ACCOUNT_ID,
                save(null, "现金备用金", PaymentAccount.TYPE_CASH, null, null, null, null)));
        assertTrue(e.getMessage().contains("账户名称已存在"));
        verify(accountMapper, never()).update(any(), any());
    }

    // ---------- 启停 ----------

    @Test
    void changeStatusWritesTargetStatus() {
        PaymentAccount existing = new PaymentAccount();
        existing.setId(ACCOUNT_ID);
        when(accountMapper.selectById(ACCOUNT_ID)).thenReturn(existing);
        when(accountMapper.selectRow(ACCOUNT_ID)).thenReturn(row("AC0007", "现金备用金",
                PaymentAccount.TYPE_CASH, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                PaymentAccount.STATUS_DISABLED));

        PaymentAccountViews.Row view = service.changeStatus(ACCOUNT_ID,
                new PaymentAccountRequests.Status(PaymentAccount.STATUS_DISABLED));

        assertEquals("停用", view.statusLabel());
        verify(accountMapper).update(any(), any());
    }

    @Test
    void changeStatusRejectsMissingAccount() {
        when(accountMapper.selectById(99L)).thenReturn(null);
        assertThrows(BizException.class,
                () -> service.changeStatus(99L, new PaymentAccountRequests.Status(2)));
    }

    // ---------- 付款可选性 ----------

    @Test
    void requireEnabledRejectsMissingAccount() {
        when(accountMapper.selectById(99L)).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> service.requireEnabled(99L));
        assertTrue(e.getMessage().contains("不存在"));
    }

    @Test
    void requireEnabledRejectsDisabledAccountWithName() {
        PaymentAccount disabled = new PaymentAccount();
        disabled.setId(ACCOUNT_ID);
        disabled.setName("现金备用金");
        disabled.setStatus(PaymentAccount.STATUS_DISABLED);
        when(accountMapper.selectById(ACCOUNT_ID)).thenReturn(disabled);

        BizException e = assertThrows(BizException.class, () -> service.requireEnabled(ACCOUNT_ID));
        assertTrue(e.getMessage().contains("现金备用金"));
        assertTrue(e.getMessage().contains("已停用"));
    }

    @Test
    void requireEnabledReturnsEnabledAccount() {
        PaymentAccount enabled = new PaymentAccount();
        enabled.setId(ACCOUNT_ID);
        enabled.setName("现金备用金");
        enabled.setStatus(PaymentAccount.STATUS_ENABLED);
        when(accountMapper.selectById(ACCOUNT_ID)).thenReturn(enabled);

        assertEquals("现金备用金", service.requireEnabled(ACCOUNT_ID).getName());
    }

    // ---------- 详情与流水 ----------

    @Test
    void detailReturnsRecentFlowsOfAccount() {
        when(accountMapper.selectFlows(eq(ACCOUNT_ID), any(), any(), any(), eq(0L), eq(10L)))
                .thenReturn(List.of(flow(8L, "PM20261227000003", 0, new BigDecimal("300.00"))));

        PaymentAccountViews.Detail detail = service.detail(ACCOUNT_ID);

        assertEquals("招商银行基本户", detail.account().name());
        assertEquals(1, detail.recentFlows().size());
        assertEquals("银行转账", detail.recentFlows().get(0).methodLabel());
        assertEquals("有效", detail.recentFlows().get(0).statusLabel());
    }

    @Test
    void flowsUseOpeningDateWhenFromOmitted() {
        when(accountMapper.countFlows(eq(ACCOUNT_ID), any(), any(), any())).thenReturn(1L);
        when(accountMapper.selectFlows(eq(ACCOUNT_ID), any(), any(), any(), eq(0L), eq(20L)))
                .thenReturn(List.of(flow(9L, "PM20261227000001", 1, new BigDecimal("500.00"))));

        PaymentAccountViews.FlowList list = service.flows(ACCOUNT_ID, null, null, null, 1, 20);

        // from 缺省取账户期初日期（2026-01-01），to 缺省取今天
        assertEquals(LocalDate.of(2026, 1, 1), list.from());
        assertEquals(LocalDate.now(), list.to());
        assertEquals(1L, list.total());
        assertEquals("已撤销", list.rows().get(0).statusLabel());
    }

    @Test
    void flowsRejectFromAfterTo() {
        BizException e = assertThrows(BizException.class,
                () -> service.flows(ACCOUNT_ID, "2026-12-28", "2026-01-01", null, 1, 20));
        assertTrue(e.getMessage().contains("结束日期不能早于开始日期"));
    }

    @Test
    void flowsRejectBadDate() {
        BizException e = assertThrows(BizException.class,
                () -> service.flows(ACCOUNT_ID, "2026/01/01", null, null, 1, 20));
        assertTrue(e.getMessage().contains("日期格式不正确"));
    }

    @Test
    void flowsRejectMissingAccount() {
        when(accountMapper.selectRow(99L)).thenReturn(null);
        assertThrows(BizException.class, () -> service.flows(99L, null, null, null, 1, 20));
    }

    // ---------- 列表 ----------

    @Test
    void listMapsKpiAndRowsWithFallbackDays() {
        when(accountMapper.countRows(any(), any())).thenReturn(1L);
        when(accountMapper.selectRows(any(), any(), eq(0L), eq(20L))).thenReturn(List.of(
                row("AC0007", "招商银行基本户", PaymentAccount.TYPE_BANK, new BigDecimal("50000.00"),
                        new BigDecimal("300.00"), new BigDecimal("49700.00"))));
        when(accountMapper.selectTotals()).thenReturn(new PaymentAccountTotalsRow(1L, 1L,
                new BigDecimal("49700.00"), new BigDecimal("300.00"), new BigDecimal("350.00"),
                new BigDecimal("1200.00"), new BigDecimal("3200.00"), new BigDecimal("1500.00")));
        when(accountMapper.selectWindowPaid(any(), any())).thenReturn(new BigDecimal("300.00"));

        PaymentAccountViews.ListView view = service.list("7", null, null, 1, 20);

        assertEquals(30, view.totals().days());
        assertEquals("近 30 天", view.totals().label());
        assertEquals(1L, view.totals().accountCount());
        assertEquals(0, new BigDecimal("49700.00").compareTo(view.totals().balanceTotal()));
        assertEquals(0, new BigDecimal("300.00").compareTo(view.totals().windowPaid()));
        assertEquals(0, new BigDecimal("350.00").compareTo(view.totals().shopPaidTotal()));
        assertEquals(1L, view.total());
        assertEquals("启用", view.rows().get(0).statusLabel());
        assertEquals(1L, view.rows().get(0).paymentCount());
    }

    @Test
    void listClampsPageSizeToFifty() {
        when(accountMapper.selectRows(any(), any(), eq(0L), eq(50L))).thenReturn(List.of());

        PaymentAccountViews.ListView view = service.list(null, null, null, 1, 200);

        assertEquals(50L, view.pageSize());
    }

    @Test
    void listRejectsTooLongKeyword() {
        BizException e = assertThrows(BizException.class,
                () -> service.list(null, "x".repeat(33), null, 1, 20));
        assertTrue(e.getMessage().contains("关键词最多 32 字"));
    }

    // ---------- 文案 ----------

    @Test
    void maskAccountNoKeepsLastFour() {
        assertEquals("**** 5678", PaymentAccountViews.maskAccountNo("6225880012345678"));
        assertEquals("****", PaymentAccountViews.maskAccountNo("1234"));
        assertNull(PaymentAccountViews.maskAccountNo("  "));
    }

    @Test
    void typeLabelsMatchThreeTypes() {
        assertEquals("银行", PaymentAccountViews.typeLabelOf(PaymentAccount.TYPE_BANK));
        assertEquals("现金", PaymentAccountViews.typeLabelOf(PaymentAccount.TYPE_CASH));
        assertEquals("第三方", PaymentAccountViews.typeLabelOf(PaymentAccount.TYPE_THIRD));
        assertEquals("未知", PaymentAccountViews.typeLabelOf(9));
    }

    // ---------- M73 收款渠道绑定 ----------

    @Test
    void createNormalizesChannelToLowercase() {
        service.create(saveWithChannel("第三方收款", PaymentAccount.TYPE_THIRD, " Alipay "));

        ArgumentCaptor<PaymentAccount> captor = ArgumentCaptor.forClass(PaymentAccount.class);
        verify(accountMapper).insert(captor.capture());
        // 归一后才能和支付单的 channel 对上，回款才归得进户
        assertEquals("alipay", captor.getValue().getChannelCode());
    }

    @Test
    void createRejectsUnknownChannel() {
        BizException e = assertThrows(BizException.class,
                () -> service.create(saveWithChannel("第三方收款", PaymentAccount.TYPE_THIRD, "unionpay")));
        assertTrue(e.getMessage().contains("收款渠道只能是 mock / wechat / alipay"));
    }

    @Test
    void createRejectsChannelBoundByAnotherAccount() {
        when(accountMapper.countByChannel(eq("wechat"), isNull())).thenReturn(1L);

        BizException e = assertThrows(BizException.class,
                () -> service.create(saveWithChannel("微信收款", PaymentAccount.TYPE_THIRD, "wechat")));
        // 一渠道一账户：否则同一笔回款归到哪个户说不清
        assertTrue(e.getMessage().contains("已绑定其它账户"), e.getMessage());
    }

    @Test
    void updateClearsChannelWhenNull() {
        PaymentAccount existing = new PaymentAccount();
        existing.setId(ACCOUNT_ID);
        when(accountMapper.selectById(ACCOUNT_ID)).thenReturn(existing);
        when(accountMapper.selectRow(ACCOUNT_ID)).thenReturn(row("AC0007", "支付宝收款", PaymentAccount.TYPE_THIRD,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));

        service.update(ACCOUNT_ID, saveWithChannel("支付宝收款", PaymentAccount.TYPE_THIRD, null));

        ArgumentCaptor<Wrapper<PaymentAccount>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(accountMapper).update(eq(null), captor.capture());
        // 解绑也要能写进去（updateById 会跳过 null）
        assertTrue(captor.getValue().getSqlSet().contains("channel_code"));
        verify(accountMapper, never()).countByChannel(anyString(), any());
    }

    // ---------- 造数 ----------

    private static PaymentAccountRequests.Save save(String code, String name, int type, String bankName,
                                                    String accountNo, String openingBalance,
                                                    LocalDate openingDate) {
        return new PaymentAccountRequests.Save(code, name, type, bankName, accountNo, null,
                openingBalance == null ? null : new BigDecimal(openingBalance), openingDate, 10, null);
    }

    private static PaymentAccountRequests.Save saveWithChannel(String name, int type, String channelCode) {
        return new PaymentAccountRequests.Save(null, name, type,
                type == PaymentAccount.TYPE_BANK ? "招商银行上海分行" : null,
                type == PaymentAccount.TYPE_BANK ? "6225880012345678" : null, channelCode,
                BigDecimal.ZERO, null, 10, null);
    }

    private static PaymentAccountRow row(String code, String name, int type, BigDecimal opening,
                                         BigDecimal paid, BigDecimal balance) {
        return row(code, name, type, opening, paid, balance, PaymentAccount.STATUS_ENABLED);
    }

    private static PaymentAccountRow row(String code, String name, int type, BigDecimal opening,
                                         BigDecimal paid, BigDecimal balance, int status) {
        return new PaymentAccountRow(ACCOUNT_ID, code, name, type,
                type == PaymentAccount.TYPE_BANK ? "招商银行上海分行" : null,
                type == PaymentAccount.TYPE_BANK ? "6225880012345678" : null,
                type == PaymentAccount.TYPE_THIRD ? "alipay" : null,
                opening, LocalDate.of(2026, 1, 1), status, 10, null, paid, paid.signum() == 0 ? 0L : 1L,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, balance);
    }

    private static AccountFlowRow flow(Long paymentId, String paymentNo, int status, BigDecimal amount) {
        return new AccountFlowRow(AccountFlowRow.SOURCE_PAYMENT, paymentId, paymentNo,
                LocalDateTime.of(LocalDate.now(), LocalTime.of(10, 0)), AccountFlowRow.DIRECTION_OUT,
                amount, 1L, "华东数码供应链", 1, null, status,
                status == 1 ? LocalDateTime.now() : null,
                status == 1 ? "重复登记" : null, null, null, 1L);
    }
}
