package com.yichen.mall.replenish.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.dto.CashTransferRequests;
import com.yichen.mall.replenish.dto.CashTransferViews;
import com.yichen.mall.replenish.entity.CashTransfer;
import com.yichen.mall.replenish.entity.PaymentAccount;
import com.yichen.mall.replenish.mapper.CashTransferMapper;
import com.yichen.mall.replenish.mapper.CashTransferRow;
import com.yichen.mall.replenish.mapper.CashTransferTotalsRow;
import com.yichen.mall.replenish.mapper.PaymentAccountMapper;
import com.yichen.mall.replenish.mapper.PaymentAccountRow;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 账户间转账（M74）：金额 &gt; 0 且两位小数不四舍五入、两侧账户必须启用、同账户拒绝、
 * 日期不得晚于今天、单号撞号顺延、撤销原因必填且幂等、区间与分页边界、详情两侧余额现算。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CashTransferServiceTest {

    private static final long TRANSFER_ID = 21L;
    private static final long FROM_ID = 7L;
    private static final long TO_ID = 8L;

    @Mock
    private CashTransferMapper transferMapper;

    @Mock
    private PaymentAccountMapper accountMapper;

    @Mock
    private AccountLockGuard lockGuard;

    private CashTransferService service;

    @BeforeEach
    void setUp() {
        service = new CashTransferService(transferMapper, accountMapper, lockGuard);
        when(accountMapper.selectById(FROM_ID)).thenReturn(account(FROM_ID, "微信零钱"));
        when(accountMapper.selectById(TO_ID)).thenReturn(account(TO_ID, "招商银行基本户"));
        when(transferMapper.selectRow(TRANSFER_ID)).thenReturn(row(CashTransfer.ACTIVE));
        doAnswer(inv -> {
            CashTransfer entity = inv.getArgument(0);
            entity.setId(TRANSFER_ID);
            return 1;
        }).when(transferMapper).insert(any(CashTransfer.class));
    }

    // ---------- 新建 ----------

    @Test
    void createRejectsZeroAmount() {
        BizException e = assertThrows(BizException.class, () -> service.create(save("0.00", TO_ID)));
        assertTrue(e.getMessage().contains("转账金额必须大于 0"));
    }

    @Test
    void createRejectsThreeDecimalsWithoutRounding() {
        BizException e = assertThrows(BizException.class, () -> service.create(save("12.345", TO_ID)));
        assertTrue(e.getMessage().contains("转账金额最多两位小数"));
    }

    @Test
    void createRejectsAmountOutOfRange() {
        BizException e = assertThrows(BizException.class, () -> service.create(save("100000000.00", TO_ID)));
        assertTrue(e.getMessage().contains("转账金额不能大于 99999999.99"));
    }

    @Test
    void createRejectsEmptyAmount() {
        CashTransferRequests.Save request = new CashTransferRequests.Save(FROM_ID, TO_ID, null,
                LocalDate.now(), null, null);
        BizException e = assertThrows(BizException.class, () -> service.create(request));
        assertTrue(e.getMessage().contains("请填写转账金额"));
    }

    @Test
    void createRejectsSameAccount() {
        BizException e = assertThrows(BizException.class, () -> service.create(save("100.00", FROM_ID)));
        assertTrue(e.getMessage().contains("转出账户与转入账户不能相同"));
    }

    @Test
    void createRejectsMissingFromAccount() {
        when(accountMapper.selectById(99L)).thenReturn(null);
        CashTransferRequests.Save request = new CashTransferRequests.Save(99L, TO_ID,
                new BigDecimal("100.00"), LocalDate.now(), null, null);
        BizException e = assertThrows(BizException.class, () -> service.create(request));
        assertTrue(e.getMessage().contains("转出账户不存在"));
    }

    @Test
    void createRejectsDisabledToAccount() {
        when(accountMapper.selectById(TO_ID)).thenReturn(account(TO_ID, "招商银行基本户",
                PaymentAccount.STATUS_DISABLED));
        BizException e = assertThrows(BizException.class, () -> service.create(save("100.00", TO_ID)));
        assertTrue(e.getMessage().contains("转入账户「招商银行基本户」已停用"));
    }

    @Test
    void createRejectsFutureDate() {
        CashTransferRequests.Save request = new CashTransferRequests.Save(FROM_ID, TO_ID,
                new BigDecimal("100.00"), LocalDate.now().plusDays(1), null, null);
        BizException e = assertThrows(BizException.class, () -> service.create(request));
        assertTrue(e.getMessage().contains("转账日期不能晚于今天"));
    }

    @Test
    void createRejectsEmptyDate() {
        CashTransferRequests.Save request = new CashTransferRequests.Save(FROM_ID, TO_ID,
                new BigDecimal("100.00"), null, null, null);
        BizException e = assertThrows(BizException.class, () -> service.create(request));
        assertTrue(e.getMessage().contains("请选择转账日期"));
    }

    @Test
    void createRejectsTooLongRemark() {
        CashTransferRequests.Save request = new CashTransferRequests.Save(FROM_ID, TO_ID,
                new BigDecimal("100.00"), LocalDate.now(), "张三", "备".repeat(201));
        BizException e = assertThrows(BizException.class, () -> service.create(request));
        assertTrue(e.getMessage().contains("备注最多 200 字"));
    }

    @Test
    void createGeneratesDailyNoAndSnapshotsBothNames() {
        when(transferMapper.countNoOfPrefix(anyString())).thenReturn(0L);
        ArgumentCaptor<CashTransfer> captor = ArgumentCaptor.forClass(CashTransfer.class);

        service.create(save("30000.00", TO_ID));

        verify(transferMapper).insert(captor.capture());
        CashTransfer saved = captor.getValue();
        assertTrue(saved.getTransferNo().startsWith("ZZ" + LocalDate.now().toString().replace("-", "")));
        assertTrue(saved.getTransferNo().endsWith("000001"));
        assertEquals("微信零钱", saved.getFromAccountName());
        assertEquals("招商银行基本户", saved.getToAccountName());
        assertEquals(CashTransfer.ACTIVE, saved.getStatus());
        assertEquals(0, new BigDecimal("30000.00").compareTo(saved.getAmount()));
    }

    @Test
    void createSkipsDuplicatedNo() {
        when(transferMapper.countNoOfPrefix(eq("ZZ" + LocalDate.now().toString().replace("-", "")
                + "000001"))).thenReturn(1L);
        when(transferMapper.countNoOfPrefix(eq("ZZ" + LocalDate.now().toString().replace("-", "")
                + "000002"))).thenReturn(0L);
        ArgumentCaptor<CashTransfer> captor = ArgumentCaptor.forClass(CashTransfer.class);

        service.create(save("100.00", TO_ID));

        verify(transferMapper).insert(captor.capture());
        assertTrue(captor.getValue().getTransferNo().endsWith("000002"));
    }

    @Test
    void createFailsWhenNoExhausted() {
        when(transferMapper.countNoOfPrefix(anyString())).thenReturn(1L);
        BizException e = assertThrows(BizException.class, () -> service.create(save("100.00", TO_ID)));
        assertTrue(e.getMessage().contains("转账单号生成失败"));
        verify(transferMapper, never()).insert(any(CashTransfer.class));
    }

    // ---------- 撤销 ----------

    @Test
    void voidRequiresReason() {
        when(transferMapper.selectById(TRANSFER_ID)).thenReturn(entity(CashTransfer.ACTIVE));
        BizException e = assertThrows(BizException.class,
                () -> service.voidTransfer(TRANSFER_ID, new CashTransferRequests.Void("  ")));
        assertTrue(e.getMessage().contains("请填写撤销原因"));
        verify(transferMapper, never()).voidTransfer(anyLong(), anyString(), any());
    }

    @Test
    void voidRejectsTooLongReason() {
        when(transferMapper.selectById(TRANSFER_ID)).thenReturn(entity(CashTransfer.ACTIVE));
        BizException e = assertThrows(BizException.class,
                () -> service.voidTransfer(TRANSFER_ID, new CashTransferRequests.Void("错".repeat(101))));
        assertTrue(e.getMessage().contains("撤销原因最多 100 字"));
    }

    @Test
    void voidRejectsMissingTransfer() {
        when(transferMapper.selectById(404L)).thenReturn(null);
        BizException e = assertThrows(BizException.class,
                () -> service.voidTransfer(404L, new CashTransferRequests.Void("日期登记错")));
        assertTrue(e.getMessage().contains("转账单不存在"));
    }

    @Test
    void voidIsIdempotentWhenAlreadyVoided() {
        CashTransfer existing = new CashTransfer();
        existing.setId(TRANSFER_ID);
        existing.setStatus(CashTransfer.VOIDED);
        when(transferMapper.selectById(TRANSFER_ID)).thenReturn(existing);
        when(transferMapper.selectRow(TRANSFER_ID)).thenReturn(row(CashTransfer.VOIDED));

        CashTransferViews.Row result = service.voidTransfer(TRANSFER_ID,
                new CashTransferRequests.Void("日期登记错"));

        assertEquals(CashTransferViews.STATUS_VOIDED, result.status());
        assertEquals("已撤销", result.statusLabel());
        assertEquals("日期登记错", result.voidReason());
    }

    // ---------- 读 ----------

    @Test
    void listRejectsInvertedRange() {
        BizException e = assertThrows(BizException.class,
                () -> service.list("2026-12-29", "2026-12-01", null, null, null, null, 1, 20));
        assertTrue(e.getMessage().contains("结束日期不能早于开始日期"));
    }

    @Test
    void listRejectsTooWideRange() {
        BizException e = assertThrows(BizException.class,
                () -> service.list("2025-01-01", "2026-12-29", null, null, null, null, 1, 20));
        assertTrue(e.getMessage().contains("转账区间不能超过"));
    }

    @Test
    void listRejectsBadDate() {
        BizException e = assertThrows(BizException.class,
                () -> service.list("2026-13-01", "2026-12-29", null, null, null, null, 1, 20));
        assertTrue(e.getMessage().contains("日期格式不正确"));
    }

    @Test
    void listRejectsLongKeyword() {
        BizException e = assertThrows(BizException.class,
                () -> service.list(null, null, "关".repeat(33), null, null, null, 1, 20));
        assertTrue(e.getMessage().contains("关键词最多 32 字"));
    }

    @Test
    void listFallsBackUnknownStatusToAllAndCapsPageSize() {
        when(transferMapper.countRows(any(), any(), isNull(), any(), any(), isNull())).thenReturn(0L);
        when(transferMapper.selectTotals(any(), any())).thenReturn(
                new CashTransferTotalsRow(new BigDecimal("35000.00"), new BigDecimal("35000.00"), 3L, 1L));

        CashTransferViews.ListView view = service.list(null, null, null, null, null, "9", 1, 500);

        assertEquals(100, view.pageSize());
        assertEquals(3, view.totals().transferCount());
        assertEquals(1, view.totals().voidedCount());
        assertEquals(0, new BigDecimal("35000.00").compareTo(view.totals().turnedOut()));
        assertEquals(0, view.totals().turnedIn().compareTo(view.totals().turnedOut()));
    }

    @Test
    void detailReturnsBothBalances() {
        when(accountMapper.selectRow(FROM_ID)).thenReturn(accountRow(FROM_ID, "20000.00"));
        when(accountMapper.selectRow(TO_ID)).thenReturn(accountRow(TO_ID, "77000.00"));

        CashTransferViews.Detail detail = service.detail(TRANSFER_ID);

        assertEquals(0, new BigDecimal("20000.00").compareTo(detail.fromBalance()));
        assertEquals(0, new BigDecimal("77000.00").compareTo(detail.toBalance()));
        assertEquals("微信零钱", detail.row().fromAccountName());
    }

    @Test
    void detailGivesNullBalanceWhenAccountDeleted() {
        when(accountMapper.selectRow(FROM_ID)).thenReturn(null);
        when(accountMapper.selectRow(TO_ID)).thenReturn(accountRow(TO_ID, "77000.00"));

        CashTransferViews.Detail detail = service.detail(TRANSFER_ID);

        assertNull(detail.fromBalance());
        assertEquals(0, new BigDecimal("77000.00").compareTo(detail.toBalance()));
    }

    // ---------- 造数 ----------

    private static CashTransferRequests.Save save(String amount, Long toAccountId) {
        return new CashTransferRequests.Save(FROM_ID, toAccountId, new BigDecimal(amount), LocalDate.now(),
                "张三", "微信提现");
    }

    private static PaymentAccount account(long id, String name) {
        return account(id, name, PaymentAccount.STATUS_ENABLED);
    }

    private static PaymentAccount account(long id, String name, int status) {
        PaymentAccount account = new PaymentAccount();
        account.setId(id);
        account.setName(name);
        account.setStatus(status);
        return account;
    }

    private static PaymentAccountRow accountRow(long id, String balance) {
        return new PaymentAccountRow(id, "AC" + id, "账户" + id, PaymentAccount.TYPE_BANK, null, null, null,
                BigDecimal.ZERO, LocalDate.now(), PaymentAccount.STATUS_ENABLED, 10, null,
                BigDecimal.ZERO, 0L, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                new BigDecimal(balance));
    }

    private static CashTransfer entity(int status) {
        CashTransfer transfer = new CashTransfer();
        transfer.setId(TRANSFER_ID);
        transfer.setTransferNo("ZZ20261229000001");
        transfer.setFromAccountId(FROM_ID);
        transfer.setFromAccountName("微信零钱");
        transfer.setToAccountId(TO_ID);
        transfer.setToAccountName("招商银行基本户");
        transfer.setAmount(new BigDecimal("30000.00"));
        transfer.setTransferDate(LocalDate.now());
        transfer.setHandler("张三");
        transfer.setStatus(status);
        return transfer;
    }

    private static CashTransferRow row(int status) {
        boolean voided = status == CashTransfer.VOIDED;
        return new CashTransferRow(TRANSFER_ID, "ZZ20261229000001", FROM_ID, "微信零钱", TO_ID,
                "招商银行基本户", new BigDecimal("30000.00"), LocalDate.now(), "张三", status,
                voided ? "日期登记错" : null, voided ? LocalDateTime.now() : null, "微信提现");
    }
}
