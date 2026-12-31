package com.yichen.mall.replenish.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.dto.PrepaymentRequests;
import com.yichen.mall.replenish.dto.PrepaymentViews;
import com.yichen.mall.replenish.entity.PaymentAccount;
import com.yichen.mall.replenish.entity.Prepayment;
import com.yichen.mall.replenish.entity.PrepaymentApply;
import com.yichen.mall.replenish.mapper.PayableQueryMapper;
import com.yichen.mall.replenish.mapper.PrepaymentApplyMapper;
import com.yichen.mall.replenish.mapper.PrepaymentApplyRow;
import com.yichen.mall.replenish.mapper.PrepaymentMapper;
import com.yichen.mall.replenish.mapper.PrepaymentQueryMapper;
import com.yichen.mall.replenish.mapper.PrepaymentRow;
import com.yichen.mall.replenish.mapper.PrepaymentSummaryRow;
import com.yichen.mall.replenish.mapper.PrepaymentTotalsRow;
import com.yichen.mall.replenish.mapper.SupplierBriefRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 供应商预付与付款冲抵（M84）：建单校验、单号、作废条件、冲抵额度、占用与归还、汇总与导出。
 *
 * <p>断言里出现的文案都是页面/e2e 要照抄的句子，改文案必须同步改这里与 e2e（同 M71/M79 做法）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PrepaymentServiceTest {

    private static final long SUPPLIER_ID = 1L;
    private static final long OTHER_SUPPLIER_ID = 2L;
    private static final long PREPAY_ID = 5L;
    private static final long ACCOUNT_ID = 3L;

    @Mock
    private PrepaymentMapper prepaymentMapper;

    @Mock
    private PrepaymentApplyMapper applyMapper;

    @Mock
    private PrepaymentQueryMapper queryMapper;

    @Mock
    private PayableQueryMapper payableMapper;

    @Mock
    private PaymentAccountService accountService;

    @Mock
    private AccountLockGuard lockGuard;

    private PrepaymentService service;

    @BeforeEach
    void setUp() {
        service = new PrepaymentService(prepaymentMapper, applyMapper, queryMapper, payableMapper,
                accountService, lockGuard);
        when(payableMapper.selectSupplierBrief(SUPPLIER_ID))
                .thenReturn(new SupplierBriefRow(SUPPLIER_ID, "华东数码供应链", 30, 0));
        when(accountService.requireEnabled(ACCOUNT_ID)).thenReturn(account(ACCOUNT_ID, "招商银行基本户"));
        when(prepaymentMapper.maxSeqOfPrefix(any())).thenReturn(7);
        when(prepaymentMapper.insert(any(Prepayment.class))).thenAnswer(inv -> {
            inv.<Prepayment>getArgument(0).setId(PREPAY_ID);
            return 1;
        });
        when(prepaymentMapper.applyUsed(anyLong(), any())).thenReturn(1);
        when(prepaymentMapper.releaseUsed(anyLong(), any())).thenReturn(1);
        when(prepaymentMapper.voidOne(anyLong(), any(), any())).thenReturn(1);
        when(applyMapper.insert(any(PrepaymentApply.class))).thenReturn(1);
        when(queryMapper.selectTotals()).thenReturn(new PrepaymentTotalsRow(new BigDecimal("2000.00"),
                new BigDecimal("500.00"), new BigDecimal("1500.00"), 1L));
        when(queryMapper.selectAmountBetween(any(), any())).thenReturn(new BigDecimal("2000.00"));
    }

    // ---------- 建单 ----------

    @Test
    void createSnapshotsSupplierAccountAndZeroUsed() {
        when(queryMapper.selectOne(PREPAY_ID)).thenReturn(row(new BigDecimal("2000.00"), BigDecimal.ZERO,
                Prepayment.ACTIVE));
        service.create(request(new BigDecimal("2000.00"), LocalDate.now(), ACCOUNT_ID), "admin");

        ArgumentCaptor<Prepayment> captor = ArgumentCaptor.forClass(Prepayment.class);
        verify(prepaymentMapper).insert(captor.capture());
        Prepayment saved = captor.getValue();
        assertEquals("华东数码供应链", saved.getSupplierName());
        assertEquals("招商银行基本户", saved.getAccountName());
        assertEquals(new BigDecimal("2000.00"), saved.getAmount());
        assertEquals(new BigDecimal("0.00"), saved.getUsedAmount());
        assertEquals(Prepayment.ACTIVE, saved.getStatus());
        assertEquals("admin", saved.getCreatedBy());
        assertTrue(saved.getPrepayNo().startsWith("PP"));
        assertEquals(16, saved.getPrepayNo().length());
        assertTrue(saved.getPrepayNo().endsWith("000008"));
    }

    @Test
    void createRejectsUnknownSupplier() {
        when(payableMapper.selectSupplierBrief(OTHER_SUPPLIER_ID)).thenReturn(null);
        BizException ex = assertThrows(BizException.class, () -> service.create(
                new PrepaymentRequests.Create(OTHER_SUPPLIER_ID, new BigDecimal("100.00"), LocalDate.now(),
                        null, 1, null), "admin"));
        assertEquals("供应商不存在，请刷新后重试", ex.getMessage());
    }

    @Test
    void createRejectsFuturePayDate() {
        BizException ex = assertThrows(BizException.class, () -> service.create(
                request(new BigDecimal("100.00"), LocalDate.now().plusDays(1), null), "admin"));
        assertEquals("付款日期不能晚于今天", ex.getMessage());
    }

    @Test
    void createRejectsTooLargeAmount() {
        BizException ex = assertThrows(BizException.class, () -> service.create(
                request(new BigDecimal("100000000.00"), LocalDate.now(), null), "admin"));
        assertTrue(ex.getMessage().startsWith("预付金额不能超过"));
    }

    @Test
    void createRejectsLockedPeriod() {
        org.mockito.Mockito.doThrow(new BizException("期间已结账")).when(lockGuard)
                .requireOpen(eq(ACCOUNT_ID), any(), any());
        BizException ex = assertThrows(BizException.class, () -> service.create(
                request(new BigDecimal("100.00"), LocalDate.now(), ACCOUNT_ID), "admin"));
        assertEquals("期间已结账", ex.getMessage());
    }

    @Test
    void createAllowsUnassignedAccount() {
        when(queryMapper.selectOne(PREPAY_ID)).thenReturn(row(new BigDecimal("100.00"), BigDecimal.ZERO,
                Prepayment.ACTIVE));
        service.create(request(new BigDecimal("100.00"), LocalDate.now(), null), "admin");

        ArgumentCaptor<Prepayment> captor = ArgumentCaptor.forClass(Prepayment.class);
        verify(prepaymentMapper).insert(captor.capture());
        assertNull(captor.getValue().getAccountId());
        assertNull(captor.getValue().getAccountName());
        verify(lockGuard, never()).requireOpen(any(), any(), any());
    }

    @Test
    void createRejectsTooLongRemark() {
        PrepaymentRequests.Create request = new PrepaymentRequests.Create(SUPPLIER_ID, new BigDecimal("100.00"),
                LocalDate.now(), null, 1, "x".repeat(201));
        BizException ex = assertThrows(BizException.class, () -> service.create(request, "admin"));
        assertEquals("备注最多 200 字", ex.getMessage());
    }

    @Test
    void createTrimsBlankRemarkToNull() {
        when(queryMapper.selectOne(PREPAY_ID)).thenReturn(row(new BigDecimal("100.00"), BigDecimal.ZERO,
                Prepayment.ACTIVE));
        service.create(new PrepaymentRequests.Create(SUPPLIER_ID, new BigDecimal("100.00"), LocalDate.now(),
                null, 1, "   "), "admin");
        ArgumentCaptor<Prepayment> captor = ArgumentCaptor.forClass(Prepayment.class);
        verify(prepaymentMapper).insert(captor.capture());
        assertNull(captor.getValue().getRemark());
    }

    // ---------- 作废 ----------

    @Test
    void voidRejectsWhenAlreadyApplied() {
        when(queryMapper.selectOne(PREPAY_ID))
                .thenReturn(row(new BigDecimal("2000.00"), new BigDecimal("500.00"), Prepayment.ACTIVE));
        BizException ex = assertThrows(BizException.class,
                () -> service.voidOne(PREPAY_ID, new PrepaymentRequests.Void("退回")));
        assertEquals("这张预付单已经冲抵过付款，不能作废（请先撤销相关付款）", ex.getMessage());
    }

    @Test
    void voidIsIdempotentWhenAlreadyVoided() {
        when(queryMapper.selectOne(PREPAY_ID))
                .thenReturn(row(new BigDecimal("2000.00"), BigDecimal.ZERO, Prepayment.VOIDED));
        PrepaymentViews.View view = service.voidOne(PREPAY_ID, new PrepaymentRequests.Void("退回"));
        assertEquals("已作废", view.statusLabel());
        verify(prepaymentMapper, never()).voidOne(anyLong(), any(), any());
    }

    @Test
    void voidRejectsBlankReason() {
        when(queryMapper.selectOne(PREPAY_ID))
                .thenReturn(row(new BigDecimal("2000.00"), BigDecimal.ZERO, Prepayment.ACTIVE));
        BizException ex = assertThrows(BizException.class,
                () -> service.voidOne(PREPAY_ID, new PrepaymentRequests.Void("  ")));
        assertEquals("请填写作废原因", ex.getMessage());
    }

    @Test
    void voidRejectsTooLongReason() {
        when(queryMapper.selectOne(PREPAY_ID))
                .thenReturn(row(new BigDecimal("2000.00"), BigDecimal.ZERO, Prepayment.ACTIVE));
        BizException ex = assertThrows(BizException.class,
                () -> service.voidOne(PREPAY_ID, new PrepaymentRequests.Void("x".repeat(101))));
        assertEquals("作废原因最多 100 字", ex.getMessage());
    }

    @Test
    void voidSucceedsAndReportsVoidedStatus() {
        PrepaymentRow voided = row(new BigDecimal("2000.00"), BigDecimal.ZERO, Prepayment.VOIDED);
        when(queryMapper.selectOne(PREPAY_ID))
                .thenReturn(row(new BigDecimal("2000.00"), BigDecimal.ZERO, Prepayment.ACTIVE))
                .thenReturn(voided);
        PrepaymentViews.View view = service.voidOne(PREPAY_ID, new PrepaymentRequests.Void("供应商退回"));
        assertEquals("已作废", view.statusLabel());
        verify(prepaymentMapper).voidOne(eq(PREPAY_ID), any(LocalDateTime.class), eq("供应商退回"));
    }

    @Test
    void voidThrowsWhenConditionalUpdateMissesAndStillActive() {
        when(queryMapper.selectOne(PREPAY_ID))
                .thenReturn(row(new BigDecimal("2000.00"), BigDecimal.ZERO, Prepayment.ACTIVE));
        when(prepaymentMapper.voidOne(anyLong(), any(), any())).thenReturn(0);
        BizException ex = assertThrows(BizException.class,
                () -> service.voidOne(PREPAY_ID, new PrepaymentRequests.Void("退回")));
        assertEquals("作废失败，请刷新后重试", ex.getMessage());
    }

    // ---------- 冲抵校验 ----------

    @Test
    void requireUsableRejectsOtherSupplier() {
        when(queryMapper.selectOne(PREPAY_ID))
                .thenReturn(row(new BigDecimal("2000.00"), BigDecimal.ZERO, Prepayment.ACTIVE));
        BizException ex = assertThrows(BizException.class,
                () -> service.requireUsable(PREPAY_ID, OTHER_SUPPLIER_ID, new BigDecimal("100.00")));
        assertEquals("预付单「PP20261231000008」不属于所选供应商", ex.getMessage());
    }

    @Test
    void requireUsableRejectsVoided() {
        when(queryMapper.selectOne(PREPAY_ID))
                .thenReturn(row(new BigDecimal("2000.00"), BigDecimal.ZERO, Prepayment.VOIDED));
        BizException ex = assertThrows(BizException.class,
                () -> service.requireUsable(PREPAY_ID, SUPPLIER_ID, new BigDecimal("100.00")));
        assertEquals("预付单「PP20261231000008」已作废，不能用于冲抵", ex.getMessage());
    }

    @Test
    void requireUsableRejectsOverBalanceWithReadableMessage() {
        when(queryMapper.selectOne(PREPAY_ID))
                .thenReturn(row(new BigDecimal("2000.00"), new BigDecimal("1500.00"), Prepayment.ACTIVE));
        BizException ex = assertThrows(BizException.class,
                () -> service.requireUsable(PREPAY_ID, SUPPLIER_ID, new BigDecimal("600.00")));
        assertTrue(ex.getMessage().startsWith("冲抵金额超过预付余额"));
        assertTrue(ex.getMessage().contains("可用 500.00"));
        assertTrue(ex.getMessage().contains("本次冲抵 600.00"));
    }

    @Test
    void requireUsableAcceptsWithinBalance() {
        PrepaymentRow row = row(new BigDecimal("2000.00"), new BigDecimal("1500.00"), Prepayment.ACTIVE);
        when(queryMapper.selectOne(PREPAY_ID)).thenReturn(row);
        assertEquals(row, service.requireUsable(PREPAY_ID, SUPPLIER_ID, new BigDecimal("500.00")));
    }

    // ---------- 占用与归还 ----------

    @Test
    void applyToPaymentOccupiesBalanceAndWritesApplyRow() {
        service.applyToPayment(PREPAY_ID, 9L, "PM20261231000001", new BigDecimal("600.00"),
                LocalDateTime.now());
        verify(prepaymentMapper).applyUsed(PREPAY_ID, new BigDecimal("600.00"));
        verify(prepaymentMapper).markUsedUp(PREPAY_ID);
        ArgumentCaptor<PrepaymentApply> captor = ArgumentCaptor.forClass(PrepaymentApply.class);
        verify(applyMapper).insert(captor.capture());
        assertEquals(PREPAY_ID, captor.getValue().getPrepaymentId());
        assertEquals(9L, captor.getValue().getPaymentId());
        assertEquals("PM20261231000001", captor.getValue().getPaymentNo());
        assertEquals(new BigDecimal("600.00"), captor.getValue().getAmount());
    }

    @Test
    void applyToPaymentThrowsWhenConditionalUpdateMisses() {
        when(prepaymentMapper.applyUsed(anyLong(), any())).thenReturn(0);
        BizException ex = assertThrows(BizException.class, () -> service.applyToPayment(PREPAY_ID, 9L,
                "PM20261231000001", new BigDecimal("600.00"), LocalDateTime.now()));
        assertEquals("预付余额不足，请刷新后重试", ex.getMessage());
        verify(applyMapper, never()).insert(any(PrepaymentApply.class));
    }

    @Test
    void applyToPaymentSkipsZeroAmount() {
        service.applyToPayment(PREPAY_ID, 9L, "PM20261231000001", BigDecimal.ZERO, LocalDateTime.now());
        verify(prepaymentMapper, never()).applyUsed(anyLong(), any());
        verify(applyMapper, never()).insert(any(PrepaymentApply.class));
    }

    @Test
    void releaseFromPaymentReturnsBalanceAndReopens() {
        service.releaseFromPayment(PREPAY_ID, new BigDecimal("600.00"));
        verify(prepaymentMapper).releaseUsed(PREPAY_ID, new BigDecimal("600.00"));
        verify(prepaymentMapper).reopen(PREPAY_ID);
    }

    @Test
    void releaseFromPaymentToleratesMiss() {
        when(prepaymentMapper.releaseUsed(anyLong(), any())).thenReturn(0);
        service.releaseFromPayment(PREPAY_ID, new BigDecimal("600.00"));
        verify(prepaymentMapper, never()).reopen(anyLong());
    }

    // ---------- 查询与导出 ----------

    @Test
    void optionsRequiresSupplier() {
        BizException ex = assertThrows(BizException.class, () -> service.options(null));
        assertEquals("请先选择供应商", ex.getMessage());
    }

    @Test
    void optionsMapsRows() {
        when(queryMapper.selectOptions(SUPPLIER_ID, 50L))
                .thenReturn(List.of(row(new BigDecimal("2000.00"), new BigDecimal("500.00"), Prepayment.ACTIVE)));
        List<PrepaymentViews.View> options = service.options(SUPPLIER_ID);
        assertEquals(1, options.size());
        assertEquals(new BigDecimal("1500.00"), options.get(0).balance());
    }

    @Test
    void summaryAccumulatesRowsAndKeepsMonthAmount() {
        when(queryMapper.selectSummary()).thenReturn(List.of(
                new PrepaymentSummaryRow(SUPPLIER_ID, "华东数码供应链", new BigDecimal("2000.00"),
                        new BigDecimal("500.00"), new BigDecimal("1500.00"), 1L, LocalDate.now()),
                new PrepaymentSummaryRow(OTHER_SUPPLIER_ID, "华南电子", new BigDecimal("1000.00"),
                        new BigDecimal("1000.00"), new BigDecimal("0.00"), 1L, LocalDate.now())));
        PrepaymentViews.Summary summary = service.summary();
        assertEquals(2, summary.suppliers().size());
        assertEquals(new BigDecimal("3000.00"), summary.totals().totalAmount());
        assertEquals(new BigDecimal("1500.00"), summary.totals().usedAmount());
        assertEquals(new BigDecimal("1500.00"), summary.totals().balance());
        assertEquals(2L, summary.totals().activeCount());
        assertEquals(new BigDecimal("2000.00"), summary.totals().monthAmount());
    }

    @Test
    void detailMarksVoidedPaymentApply() {
        when(queryMapper.selectOne(PREPAY_ID))
                .thenReturn(row(new BigDecimal("2000.00"), new BigDecimal("500.00"), Prepayment.ACTIVE));
        when(queryMapper.selectApplies(PREPAY_ID)).thenReturn(List.of(
                new PrepaymentApplyRow(1L, 9L, "PM20261231000001", new BigDecimal("500.00"), LocalDateTime.now(),
                        1, LocalDateTime.now())));
        PrepaymentViews.Detail detail = service.detail(PREPAY_ID);
        assertEquals(1, detail.applies().size());
        assertTrue(detail.applies().get(0).paymentVoided());
        assertEquals("有效", detail.prepayment().statusLabel());
    }

    @Test
    void listSkipsRowQueryWhenTotalIsZero() {
        when(queryMapper.countList(any(), any(), any(), any(), any())).thenReturn(0L);
        PrepaymentViews.ListView view = service.list(null, null, null, null, null, 1, 20);
        assertEquals(0L, view.page().getTotal().longValue());
        assertTrue(view.page().getRecords().isEmpty());
        verify(queryMapper, never()).selectList(any(), any(), any(), any(), any(), anyLong(), anyLong());
    }

    @Test
    void listTurnsToIntoExclusiveNextDay() {
        when(queryMapper.countList(any(), any(), any(), any(), any())).thenReturn(0L);
        service.list(null, null, "2026-12-01", "2026-12-31", null, 1, 20);
        verify(queryMapper).countList(null, null, LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 1), null);
    }

    @Test
    void listRejectsTooLongKeyword() {
        BizException ex = assertThrows(BizException.class,
                () -> service.list(null, null, null, null, "x".repeat(33), 1, 20));
        assertEquals("关键词最多 32 字", ex.getMessage());
    }

    @Test
    void listRejectsBadDateText() {
        BizException ex = assertThrows(BizException.class,
                () -> service.list(null, null, "2026/12/01", null, null, 1, 20));
        assertEquals("日期格式不正确，应为 yyyy-MM-dd", ex.getMessage());
    }

    @Test
    void exportWritesBomHeaderAndElevenColumns() {
        when(queryMapper.selectForExport(any(), any(), any(), any(), any(), anyLong())).thenReturn(List.of(
                new PrepaymentRow(PREPAY_ID, "PP20261231000001", SUPPLIER_ID, "华东数码,供应链",
                        new BigDecimal("2000.00"), new BigDecimal("500.00"), LocalDate.of(2026, 12, 31),
                        ACCOUNT_ID, "招商银行基本户", 1, Prepayment.ACTIVE, null, null, "首批",
                        "admin", LocalDateTime.now(), 1L)));
        byte[] body = service.export(null, null, null, null, null);
        String text = new String(body, StandardCharsets.UTF_8);
        assertTrue(text.startsWith("\uFEFF"));
        String header = text.substring(1).split("\n")[0];
        assertEquals("prepayNo,payDate,supplierName,amount,usedAmount,balance,accountName,methodLabel,"
                + "statusLabel,remark,applyCount", header);
        assertTrue(text.contains("\"华东数码,供应链\""));
        assertTrue(text.contains("1500.00"));
        assertTrue(text.contains("银行转账"));
    }

    @Test
    void exportRejectsMoreThanTwentyThousandRows() {
        PrepaymentRow template = row(new BigDecimal("1.00"), BigDecimal.ZERO, Prepayment.ACTIVE);
        List<PrepaymentRow> many = new java.util.ArrayList<>();
        for (int i = 0; i < 20001; i++) {
            many.add(template);
        }
        when(queryMapper.selectForExport(any(), any(), any(), any(), any(), anyLong())).thenReturn(many);
        BizException ex = assertThrows(BizException.class, () -> service.export(null, null, null, null, null));
        assertEquals("导出行数超过 20000 行，请缩小筛选范围", ex.getMessage());
    }

    // ---------- 文案 ----------

    @Test
    void labelsCoverAllStatusesAndMethods() {
        assertEquals("银行转账", PrepaymentService.methodLabel(1));
        assertEquals("现金", PrepaymentService.methodLabel(2));
        assertEquals("其它", PrepaymentService.methodLabel(3));
        assertEquals("有效", PrepaymentService.statusLabel(1));
        assertEquals("已用完", PrepaymentService.statusLabel(2));
        assertEquals("已作废", PrepaymentService.statusLabel(3));
        assertFalse(PrepaymentService.statusLabel(null).isEmpty());
    }

    // ---------- 辅助 ----------

    private static PrepaymentRequests.Create request(BigDecimal amount, LocalDate payDate, Long accountId) {
        return new PrepaymentRequests.Create(SUPPLIER_ID, amount, payDate, accountId, 1, "首批货款");
    }

    private static PaymentAccount account(long id, String name) {
        PaymentAccount account = new PaymentAccount();
        account.setId(id);
        account.setName(name);
        account.setStatus(PaymentAccount.STATUS_ENABLED);
        return account;
    }

    private static PrepaymentRow row(BigDecimal amount, BigDecimal used, int status) {
        return new PrepaymentRow(PREPAY_ID, "PP20261231000008", SUPPLIER_ID, "华东数码供应链", amount, used,
                LocalDate.now(), ACCOUNT_ID, "招商银行基本户", 1, status, null, null, null, "admin",
                LocalDateTime.now(), 0L);
    }
}
