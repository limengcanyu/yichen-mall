package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.dto.PaymentRequests;
import com.yichen.mall.replenish.dto.PaymentViews;
import com.yichen.mall.replenish.entity.Payment;
import com.yichen.mall.replenish.entity.PaymentAccount;
import com.yichen.mall.replenish.entity.PaymentItem;
import com.yichen.mall.replenish.mapper.PayableQueryMapper;
import com.yichen.mall.replenish.mapper.PayableRow;
import com.yichen.mall.replenish.mapper.PaymentItemMapper;
import com.yichen.mall.replenish.mapper.PaymentMapper;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceQueryMapper;
import com.yichen.mall.replenish.mapper.ReceiptAmountRow;
import com.yichen.mall.replenish.mapper.SupplierBriefRow;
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
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 付款登记与撤销（M71）：金额服务端重算、逐单冲销不超付、跨供应商拒绝、金额待补禁止付款、
 * 明细去重、撤销幂等与 0 行回查。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PurchasePaymentServiceTest {

    private static final long SUPPLIER_ID = 1L;
    private static final long RECEIPT_ID = 31L;

    @Mock
    private PaymentMapper paymentMapper;

    @Mock
    private PaymentItemMapper paymentItemMapper;

    @Mock
    private PayableQueryMapper payableMapper;

    @Mock
    private PaymentAccountService accountService;

    @Mock
    private AccountLockGuard lockGuard;

    @Mock
    private PurchaseInvoiceQueryMapper invoiceMapper;

    private PurchasePaymentService service;

    /** LambdaQueryWrapper / LambdaUpdateWrapper 需要实体元数据缓存；纯单测无 Spring 容器，手动初始化。 */
    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Payment.class);
        TableInfoHelper.initTableInfo(assistant, PaymentItem.class);
    }

    @BeforeEach
    void setUp() {
        service = new PurchasePaymentService(paymentMapper, paymentItemMapper, payableMapper, accountService, lockGuard,
                invoiceMapper);
        when(payableMapper.selectSupplierBrief(SUPPLIER_ID))
                .thenReturn(new SupplierBriefRow(SUPPLIER_ID, "华东数码供应链", 30, 0));
        when(payableMapper.selectPayable(RECEIPT_ID)).thenReturn(receipt(RECEIPT_ID, SUPPLIER_ID,
                "RR20261227000001", new BigDecimal("1180.00"), new BigDecimal("0.00"), 0));
        when(paymentMapper.selectCount(any())).thenReturn(0L);
        when(paymentMapper.insert(any(Payment.class))).thenAnswer(inv -> {
            inv.<Payment>getArgument(0).setId(8L);
            return 1;
        });
        when(paymentItemMapper.insert(any(PaymentItem.class))).thenReturn(1);
        when(payableMapper.paidOf(anyLong())).thenReturn(BigDecimal.ZERO);
    }

    // ---------- 登记 ----------

    @Test
    void createSumsAmountAndWritesItems() {
        PaymentViews.CreateResult result = service.create(
                request(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 1,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("600.00"))),
                "admin");

        assertEquals(8L, result.paymentId());
        assertEquals(0, new BigDecimal("600.00").compareTo(result.amount()));
        assertEquals(1, result.itemCount());
        assertEquals("华东数码供应链", result.supplierName());

        ArgumentCaptor<Payment> captor = ArgumentCaptor.forClass(Payment.class);
        verify(paymentMapper).insert(captor.capture());
        assertEquals(Payment.ACTIVE, captor.getValue().getStatus());
        assertTrue(captor.getValue().getPaymentNo().startsWith("PM"));
        verify(paymentItemMapper, times(1)).insert(any(PaymentItem.class));
    }

    @Test
    void createAcceptsMultipleReceiptsOfSameSupplier() {
        when(payableMapper.selectPayable(32L)).thenReturn(receipt(32L, SUPPLIER_ID,
                "RR20261227000002", new BigDecimal("400.00"), new BigDecimal("100.00"), 0));

        PaymentViews.CreateResult result = service.create(
                request(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 2,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("600.00")),
                        new PaymentRequests.Item(32L, new BigDecimal("300.00"))),
                "admin");

        assertEquals(0, new BigDecimal("900.00").compareTo(result.amount()));
        assertEquals(2, result.itemCount());
        verify(paymentItemMapper, times(2)).insert(any(PaymentItem.class));
    }

    @Test
    void createRejectsMissingReceipt() {
        when(payableMapper.selectPayable(99L)).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> service.create(
                request(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 1,
                        new PaymentRequests.Item(99L, new BigDecimal("10.00"))), "admin"));
        assertTrue(e.getMessage().contains("到货单不存在"));
    }

    @Test
    void createRejectsReceiptWithoutSupplier() {
        when(payableMapper.selectPayable(RECEIPT_ID)).thenReturn(receipt(RECEIPT_ID, null,
                "RR20261227000001", new BigDecimal("1180.00"), BigDecimal.ZERO, 0));
        BizException e = assertThrows(BizException.class, () -> service.create(
                request(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 1,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("10.00"))), "admin"));
        assertTrue(e.getMessage().contains("没指定供应商"));
    }

    @Test
    void createRejectsOtherSupplierReceipt() {
        when(payableMapper.selectPayable(RECEIPT_ID)).thenReturn(receipt(RECEIPT_ID, 2L,
                "RR20261227000001", new BigDecimal("1180.00"), BigDecimal.ZERO, 0));
        BizException e = assertThrows(BizException.class, () -> service.create(
                request(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 1,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("10.00"))), "admin"));
        assertTrue(e.getMessage().contains("不属于供应商"));
    }

    @Test
    void createRejectsPendingCostReceipt() {
        when(payableMapper.selectPayable(RECEIPT_ID)).thenReturn(receipt(RECEIPT_ID, SUPPLIER_ID,
                "RR20261227000001", null, BigDecimal.ZERO, 2));
        BizException e = assertThrows(BizException.class, () -> service.create(
                request(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 1,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("10.00"))), "admin"));
        assertTrue(e.getMessage().contains("金额待补"));
        verify(paymentMapper, never()).insert(any(Payment.class));
    }

    @Test
    void createRejectsOverpayWithPayableHint() {
        when(payableMapper.selectPayable(RECEIPT_ID)).thenReturn(receipt(RECEIPT_ID, SUPPLIER_ID,
                "RR20261227000001", new BigDecimal("1180.00"), new BigDecimal("600.00"), 0));
        BizException e = assertThrows(BizException.class, () -> service.create(
                request(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 1,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("600.00"))), "admin"));
        assertTrue(e.getMessage().contains("本次最多可付 580.00 元"));
    }

    @Test
    void createRejectsDuplicateReceiptInOnePayment() {
        BizException e = assertThrows(BizException.class, () -> service.create(
                request(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 1,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("100.00")),
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("200.00"))), "admin"));
        assertTrue(e.getMessage().contains("只能填一次"));
    }

    @Test
    void createRejectsFuturePaidAt() {
        BizException e = assertThrows(BizException.class, () -> service.create(
                request(SUPPLIER_ID, LocalDateTime.now().plusDays(2), 1,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("100.00"))), "admin"));
        assertTrue(e.getMessage().contains("不能晚于当前时间"));
    }

    @Test
    void createRejectsUnknownSupplier() {
        when(payableMapper.selectSupplierBrief(9L)).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> service.create(
                request(9L, LocalDateTime.now().minusDays(1), 1,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("100.00"))), "admin"));
        assertTrue(e.getMessage().contains("供应商不存在"));
    }

    @Test
    void createRejectsWhenConcurrentPaymentTookTheRest() {
        // 二次校验：插入后回查发现已付超应付（被并发付款抢先）
        when(payableMapper.paidOf(RECEIPT_ID)).thenReturn(new BigDecimal("1780.00"));
        BizException e = assertThrows(BizException.class, () -> service.create(
                request(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 1,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("600.00"))), "admin"));
        assertTrue(e.getMessage().contains("超出可付金额"));
    }

    @Test
    void createWritesAccountSnapshotWhenAccountGiven() {
        PaymentAccount account = new PaymentAccount();
        account.setId(3L);
        account.setName("现金备用金");
        account.setStatus(PaymentAccount.STATUS_ENABLED);
        when(accountService.requireEnabled(3L)).thenReturn(account);

        service.create(new PaymentRequests.Create(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 2, 3L,
                "现金付款", List.of(new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("100.00")))), "admin");

        ArgumentCaptor<Payment> captor = ArgumentCaptor.forClass(Payment.class);
        verify(paymentMapper).insert(captor.capture());
        assertEquals(3L, captor.getValue().getAccountId());
        assertEquals("现金备用金", captor.getValue().getAccountName());
    }

    @Test
    void createRejectsDisabledAccountWithoutWritingPayment() {
        when(accountService.requireEnabled(3L)).thenThrow(
                new BizException("付款账户「现金备用金」已停用，请换一个账户"));

        BizException e = assertThrows(BizException.class, () -> service.create(
                new PaymentRequests.Create(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 1, 3L, null,
                        List.of(new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("100.00")))), "admin"));

        assertTrue(e.getMessage().contains("已停用"));
        verify(paymentMapper, never()).insert(any(Payment.class));
    }

    // ---------- 列表 ----------

    @Test
    void listGroupsItemsByPayment() {
        Payment payment = payment(8L, Payment.ACTIVE);
        when(paymentMapper.selectPage(any(), any())).thenAnswer(inv -> {
            com.baomidou.mybatisplus.extension.plugins.pagination.Page<Payment> page =
                    inv.getArgument(0);
            page.setRecords(List.of(payment));
            page.setTotal(1L);
            return page;
        });
        when(paymentItemMapper.selectList(any())).thenReturn(List.of(
                item(15L, 8L, RECEIPT_ID, "RR20261227000001", "600.00"),
                item(16L, 8L, 32L, "RR20261227000002", "200.00")));

        PageResult<PaymentViews.View> page = service.list(SUPPLIER_ID, null, 1, 20);

        assertEquals(1L, page.getTotal());
        assertEquals(2, page.getRecords().get(0).itemCount());
        assertEquals("RR20261227000002", page.getRecords().get(0).items().get(1).receiptNo());
        assertEquals("有效", page.getRecords().get(0).statusLabel());
    }

    // ---------- 撤销 ----------

    @Test
    void voidFlipsStatusAndReturnsCurrent() {
        Payment active = payment(8L, Payment.ACTIVE);
        Payment voided = payment(8L, Payment.VOIDED);
        when(paymentMapper.selectById(8L)).thenReturn(active, voided);
        when(paymentMapper.update(any(), any())).thenReturn(1);
        when(paymentItemMapper.selectByPayment(8L)).thenReturn(List.of());

        PaymentViews.View view = service.voidPayment(8L, new PaymentRequests.Void("重复登记"));

        assertEquals(PaymentViews.VOIDED, view.status());
        assertEquals("已撤销", view.statusLabel());
    }

    @Test
    void voidIsIdempotentOnAlreadyVoided() {
        Payment voided = payment(8L, Payment.VOIDED);
        when(paymentMapper.selectById(8L)).thenReturn(voided);
        when(paymentMapper.update(any(), any())).thenReturn(0);
        when(paymentItemMapper.selectByPayment(8L)).thenReturn(List.of());

        PaymentViews.View view = service.voidPayment(8L, new PaymentRequests.Void("再撤一次"));

        assertEquals(PaymentViews.VOIDED, view.status());
    }

    @Test
    void voidRejectsMissingPayment() {
        when(paymentMapper.selectById(99L)).thenReturn(null);
        assertThrows(BizException.class,
                () -> service.voidPayment(99L, new PaymentRequests.Void("不存在")));
    }

    @Test
    void voidRejectsBlankReason() {
        when(paymentMapper.selectById(8L)).thenReturn(payment(8L, Payment.ACTIVE));
        assertThrows(BizException.class, () -> service.voidPayment(8L, new PaymentRequests.Void("  ")));
    }

    // ---------- 见票付款（M79） ----------

    @Test
    void createIgnoresInvoiceWhenSupplierNotRequiring() {
        // 开关关闭：票额为 0 也能付满应付（老规则）
        when(invoiceMapper.selectReceiptAmounts(any())).thenReturn(List.of(
                invoiced(RECEIPT_ID, "0.00")));

        PaymentViews.CreateResult result = service.create(
                request(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 1,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("1180.00"))), "admin");

        assertEquals(0, new BigDecimal("1180.00").compareTo(result.amount()));
    }

    @Test
    void createRejectsWhenRequiresInvoiceButNoInvoice() {
        when(payableMapper.selectSupplierBrief(SUPPLIER_ID))
                .thenReturn(new SupplierBriefRow(SUPPLIER_ID, "华东数码供应链", 30, 1));
        when(invoiceMapper.selectReceiptAmounts(any())).thenReturn(List.of(invoiced(RECEIPT_ID, "0.00")));

        BizException e = assertThrows(BizException.class, () -> service.create(
                request(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 1,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("600.00"))), "admin"));

        assertTrue(e.getMessage().contains("已开启见票付款"));
        assertTrue(e.getMessage().contains("已开票 0.00 元"));
        assertTrue(e.getMessage().contains("本次最多可付 0.00 元"));
        verify(paymentMapper, never()).insert(any(Payment.class));
    }

    @Test
    void createAllowsPaymentUpToInvoicedAmount() {
        when(payableMapper.selectSupplierBrief(SUPPLIER_ID))
                .thenReturn(new SupplierBriefRow(SUPPLIER_ID, "华东数码供应链", 30, 1));
        when(invoiceMapper.selectReceiptAmounts(any())).thenReturn(List.of(invoiced(RECEIPT_ID, "600.00")));

        PaymentViews.CreateResult result = service.create(
                request(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 1,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("600.00"))), "admin");

        assertEquals(0, new BigDecimal("600.00").compareTo(result.amount()));
    }

    @Test
    void createRejectsPaymentAboveInvoicedAmount() {
        when(payableMapper.selectSupplierBrief(SUPPLIER_ID))
                .thenReturn(new SupplierBriefRow(SUPPLIER_ID, "华东数码供应链", 30, 1));
        when(invoiceMapper.selectReceiptAmounts(any())).thenReturn(List.of(invoiced(RECEIPT_ID, "600.00")));

        BizException e = assertThrows(BizException.class, () -> service.create(
                request(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 1,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("700.00"))), "admin"));

        assertTrue(e.getMessage().contains("本次最多可付 600.00 元"));
        verify(paymentMapper, never()).insert(any(Payment.class));
    }

    @Test
    void createCapsAtPayableWhenInvoiceOverIssued() {
        // 多开的票不放宽上限：票 2000 > 应付 1180，仍只能付 1180
        when(payableMapper.selectSupplierBrief(SUPPLIER_ID))
                .thenReturn(new SupplierBriefRow(SUPPLIER_ID, "华东数码供应链", 30, 1));
        when(invoiceMapper.selectReceiptAmounts(any())).thenReturn(List.of(invoiced(RECEIPT_ID, "2000.00")));

        PaymentViews.CreateResult result = service.create(
                request(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 1,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("1180.00"))), "admin");

        assertEquals(0, new BigDecimal("1180.00").compareTo(result.amount()));
    }

    @Test
    void createRechecksInvoiceOnSecondPass() {
        // 插入后回查发现票被并发作废：已付 0 已落库，但可付上限已归零
        when(payableMapper.selectSupplierBrief(SUPPLIER_ID))
                .thenReturn(new SupplierBriefRow(SUPPLIER_ID, "华东数码供应链", 30, 1));
        when(invoiceMapper.selectReceiptAmounts(any())).thenReturn(
                List.of(invoiced(RECEIPT_ID, "1180.00")), List.of(invoiced(RECEIPT_ID, "0.00")));
        when(payableMapper.paidOf(RECEIPT_ID)).thenReturn(new BigDecimal("1180.00"));

        BizException e = assertThrows(BizException.class, () -> service.create(
                request(SUPPLIER_ID, LocalDateTime.now().minusDays(1), 1,
                        new PaymentRequests.Item(RECEIPT_ID, new BigDecimal("1180.00"))), "admin"));

        assertTrue(e.getMessage().contains("超出可付金额"));
    }

    @Test
    void invoiceCapTakesMinOfPayableAndInvoiced() {
        assertEquals(new BigDecimal("0.00"), PurchasePaymentService.invoiceCapOf(
                new BigDecimal("1180.00"), new BigDecimal("0.00"), BigDecimal.ZERO));
        assertEquals(new BigDecimal("600.00"), PurchasePaymentService.invoiceCapOf(
                new BigDecimal("1180.00"), new BigDecimal("900.00"), new BigDecimal("300.00")));
        assertEquals(new BigDecimal("1180.00"), PurchasePaymentService.invoiceCapOf(
                new BigDecimal("1180.00"), new BigDecimal("2000.00"), BigDecimal.ZERO));
        // 已付超过票额：收敛为 0，不返回负数
        assertEquals(new BigDecimal("0.00"), PurchasePaymentService.invoiceCapOf(
                new BigDecimal("1180.00"), new BigDecimal("600.00"), new BigDecimal("900.00")));
    }

    // ---------- 造数 ----------

    private static PaymentRequests.Create request(Long supplierId, LocalDateTime paidAt, int method,
                                                  PaymentRequests.Item... items) {
        return new PaymentRequests.Create(supplierId, paidAt, method, null, "首批货款", List.of(items));
    }

    private static PayableRow receipt(Long receiptId, Long supplierId, String receiptNo, BigDecimal payable,
                                      BigDecimal paid, int missing) {
        return new PayableRow(receiptId, receiptNo, "CG20261225000001", supplierId,
                supplierId == null ? null : "供应商" + supplierId,
                LocalDateTime.of(2026, 12, 20, 10, 0), 30, LocalDate.of(2027, 1, 19), payable, paid, missing);
    }

    private static ReceiptAmountRow invoiced(Long receiptId, String invoiced) {
        return new ReceiptAmountRow(receiptId, "RR20261227000001", SUPPLIER_ID, new BigDecimal("1180.00"),
                new BigDecimal(invoiced), 0);
    }

    private static Payment payment(Long id, int status) {
        Payment payment = new Payment();
        payment.setId(id);
        payment.setPaymentNo("PM20261227000001");
        payment.setSupplierId(SUPPLIER_ID);
        payment.setSupplierName("华东数码供应链");
        payment.setPaidAt(LocalDateTime.of(2026, 12, 26, 15, 0));
        payment.setAmount(new BigDecimal("800.00"));
        payment.setMethod(Payment.METHOD_TRANSFER);
        payment.setStatus(status);
        payment.setCreatedBy("admin");
        return payment;
    }

    private static PaymentItem item(Long id, Long paymentId, Long receiptId, String receiptNo, String amount) {
        PaymentItem item = new PaymentItem();
        item.setId(id);
        item.setPaymentId(paymentId);
        item.setReceiptId(receiptId);
        item.setReceiptNo(receiptNo);
        item.setAmount(new BigDecimal(amount));
        return item;
    }
}
