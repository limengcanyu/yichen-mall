package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.replenish.dto.PurchaseInvoiceRequests;
import com.yichen.mall.replenish.dto.PurchaseInvoiceViews;
import com.yichen.mall.replenish.entity.PurchaseInvoice;
import com.yichen.mall.replenish.entity.PurchaseInvoiceItem;
import com.yichen.mall.replenish.entity.PurchaseInvoiceRed;
import com.yichen.mall.replenish.entity.PurchaseInvoiceRedItem;
import com.yichen.mall.replenish.mapper.InvoicePaidRow;
import com.yichen.mall.replenish.mapper.InvoiceSummaryRow;
import com.yichen.mall.replenish.mapper.OpenReceiptRow;
import com.yichen.mall.replenish.mapper.OpenReceiptTotalsRow;
import com.yichen.mall.replenish.mapper.PayableQueryMapper;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceItemMapper;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceMapper;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceQueryMapper;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceRedItemMapper;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceRedMapper;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceRedRow;
import com.yichen.mall.replenish.mapper.ReceiptAmountRow;
import com.yichen.mall.replenish.mapper.RedItemRow;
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
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 采购发票（M77）：金额服务端重算（税额 2 位 HALF_UP）、逐单不超待开票额（含容差）、
 * 跨供应商与未指定供应商拒绝、缺价禁止开票、同号重复、税率档位、作废幂等、汇总与导出。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PurchaseInvoiceServiceTest {

    private static final long SUPPLIER_ID = 1L;
    private static final long RECEIPT_ID = 31L;
    private static final String RECEIPT_NO = "RR20261228000001";

    @Mock
    private PurchaseInvoiceMapper invoiceMapper;

    @Mock
    private PurchaseInvoiceItemMapper itemMapper;

    @Mock
    private PurchaseInvoiceRedMapper redMapper;

    @Mock
    private PurchaseInvoiceRedItemMapper redItemMapper;

    @Mock
    private PurchaseInvoiceQueryMapper queryMapper;

    @Mock
    private PayableQueryMapper payableMapper;

    private PurchaseInvoiceService service;

    /** Lambda 包装器需要实体元数据缓存；纯单测无 Spring 容器，手动初始化。 */
    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, PurchaseInvoice.class);
        TableInfoHelper.initTableInfo(assistant, PurchaseInvoiceItem.class);
        TableInfoHelper.initTableInfo(assistant, PurchaseInvoiceRed.class);
        TableInfoHelper.initTableInfo(assistant, PurchaseInvoiceRedItem.class);
    }

    @BeforeEach
    void setUp() {
        service = new PurchaseInvoiceService(invoiceMapper, itemMapper, redMapper, redItemMapper,
                queryMapper, payableMapper, new CsvCodec(), new BigDecimal("0.01"));
        when(payableMapper.selectSupplierBrief(SUPPLIER_ID))
                .thenReturn(new SupplierBriefRow(SUPPLIER_ID, "华东数码供应链", 30, 0));
        when(queryMapper.countActiveInvoiceNo(any(), any(), any())).thenReturn(0L);
        when(queryMapper.selectReceiptAmounts(anyList())).thenReturn(List.of(
                new ReceiptAmountRow(RECEIPT_ID, RECEIPT_NO, SUPPLIER_ID, new BigDecimal("1200.00"),
                        BigDecimal.ZERO, 0)));
        when(invoiceMapper.insert(any(PurchaseInvoice.class))).thenAnswer(inv -> {
            inv.<PurchaseInvoice>getArgument(0).setId(3L);
            return 1;
        });
        when(itemMapper.insert(any(PurchaseInvoiceItem.class))).thenReturn(1);
    }

    // ---------- 登记 ----------

    @Test
    void createSumsAmountTaxAndTotal() {
        PurchaseInvoiceViews.CreateResult result = service.create(
                request("FP001", LocalDate.now().minusDays(1), new BigDecimal("13"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("1200.00"))),
                "admin");

        assertEquals(3L, result.invoiceId());
        assertEquals(0, new BigDecimal("1200.00").compareTo(result.amount()));
        assertEquals(0, new BigDecimal("156.00").compareTo(result.taxAmount()));
        assertEquals(0, new BigDecimal("1356.00").compareTo(result.totalAmount()));
        assertEquals(1, result.itemCount());

        ArgumentCaptor<PurchaseInvoice> captor = ArgumentCaptor.forClass(PurchaseInvoice.class);
        verify(invoiceMapper).insert(captor.capture());
        PurchaseInvoice saved = captor.getValue();
        assertEquals("FP001", saved.getInvoiceNo());
        assertEquals("华东数码供应链", saved.getSupplierName());
        assertEquals(PurchaseInvoice.ACTIVE, saved.getStatus());
        assertEquals(0, new BigDecimal("13").compareTo(saved.getTaxRate()));
        assertEquals("admin", saved.getCreatedBy());
    }

    @Test
    void createWithZeroTaxKeepsTaxAmountZero() {
        PurchaseInvoiceViews.CreateResult result = service.create(
                request("FP002", LocalDate.now(), BigDecimal.ZERO,
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("99.99"))),
                "admin");
        assertEquals(0, BigDecimal.ZERO.compareTo(result.taxAmount()));
        assertEquals(0, new BigDecimal("99.99").compareTo(result.totalAmount()));
    }

    @Test
    void createRoundsTaxHalfUp() {
        // 100.05 × 13% = 13.0065 → 13.01（HALF_UP）
        PurchaseInvoiceViews.CreateResult result = service.create(
                request("FP003", LocalDate.now(), new BigDecimal("13"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("100.05"))),
                "admin");
        assertEquals(0, new BigDecimal("13.01").compareTo(result.taxAmount()));
    }

    @Test
    void createRejectsAmountAboveOpen() {
        BizException error = assertThrows(BizException.class, () -> service.create(
                request("FP004", LocalDate.now(), new BigDecimal("13"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("1200.02"))),
                "admin"));
        assertTrue(error.getMessage().contains("待开票 1200.00 元，本次 1200.02 元"));
        verify(invoiceMapper, never()).insert(any(PurchaseInvoice.class));
    }

    @Test
    void createAllowsToleranceCent() {
        PurchaseInvoiceViews.CreateResult result = service.create(
                request("FP005", LocalDate.now(), new BigDecimal("13"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("1200.01"))),
                "admin");
        assertEquals(0, new BigDecimal("1200.01").compareTo(result.amount()));
    }

    @Test
    void createRejectsPartiallyInvoicedReceiptBeyondRest() {
        when(queryMapper.selectReceiptAmounts(anyList())).thenReturn(List.of(
                new ReceiptAmountRow(RECEIPT_ID, RECEIPT_NO, SUPPLIER_ID, new BigDecimal("1200.00"),
                        new BigDecimal("900.00"), 0)));
        BizException error = assertThrows(BizException.class, () -> service.create(
                request("FP006", LocalDate.now(), new BigDecimal("13"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("300.02"))),
                "admin"));
        assertTrue(error.getMessage().contains("待开票 300.00 元"));
    }

    @Test
    void createRejectsReceiptOfAnotherSupplier() {
        when(queryMapper.selectReceiptAmounts(anyList())).thenReturn(List.of(
                new ReceiptAmountRow(RECEIPT_ID, RECEIPT_NO, 2L, new BigDecimal("1200.00"),
                        BigDecimal.ZERO, 0)));
        BizException error = assertThrows(BizException.class, () -> service.create(
                request("FP007", LocalDate.now(), new BigDecimal("13"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("100.00"))),
                "admin"));
        assertTrue(error.getMessage().contains("不属于供应商"));
    }

    @Test
    void createRejectsReceiptWithoutSupplier() {
        when(queryMapper.selectReceiptAmounts(anyList())).thenReturn(List.of(
                new ReceiptAmountRow(RECEIPT_ID, RECEIPT_NO, null, new BigDecimal("1200.00"),
                        BigDecimal.ZERO, 0)));
        BizException error = assertThrows(BizException.class, () -> service.create(
                request("FP008", LocalDate.now(), new BigDecimal("13"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("100.00"))),
                "admin"));
        assertTrue(error.getMessage().contains("没指定供应商"));
    }

    @Test
    void createRejectsPendingCostReceipt() {
        when(queryMapper.selectReceiptAmounts(anyList())).thenReturn(List.of(
                new ReceiptAmountRow(RECEIPT_ID, RECEIPT_NO, SUPPLIER_ID, null, BigDecimal.ZERO, 2)));
        BizException error = assertThrows(BizException.class, () -> service.create(
                request("FP009", LocalDate.now(), new BigDecimal("13"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("100.00"))),
                "admin"));
        assertTrue(error.getMessage().contains("金额待补，无法开票"));
        assertTrue(error.getMessage().contains("2 行缺成本价"));
    }

    @Test
    void createRejectsDuplicateReceiptInOneInvoice() {
        BizException error = assertThrows(BizException.class, () -> service.create(
                request("FP010", LocalDate.now(), new BigDecimal("13"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("100.00")),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("200.00"))),
                "admin"));
        assertTrue(error.getMessage().contains("同一张到货单只能填一次"));
    }

    @Test
    void createRejectsDuplicateInvoiceNoOfSameSupplier() {
        when(queryMapper.countActiveInvoiceNo(any(), any(), any())).thenReturn(1L);
        BizException error = assertThrows(BizException.class, () -> service.create(
                request("FP011", LocalDate.now(), new BigDecimal("13"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("100.00"))),
                "admin"));
        assertTrue(error.getMessage().contains("已登记过"));
    }

    @Test
    void createRejectsFutureInvoiceDate() {
        BizException error = assertThrows(BizException.class, () -> service.create(
                request("FP012", LocalDate.now().plusDays(1), new BigDecimal("13"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("100.00"))),
                "admin"));
        assertEquals("开票日期不能晚于今天", error.getMessage());
    }

    @Test
    void createRejectsUnsupportedTaxRate() {
        BizException error = assertThrows(BizException.class, () -> service.create(
                request("FP013", LocalDate.now(), new BigDecimal("3"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("100.00"))),
                "admin"));
        assertEquals("税率只能是 0 / 6 / 9 / 13", error.getMessage());
    }

    @Test
    void createRejectsBlankInvoiceNo() {
        BizException error = assertThrows(BizException.class, () -> service.create(
                request("   ", LocalDate.now(), new BigDecimal("13"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("100.00"))),
                "admin"));
        assertEquals("发票号不能为空", error.getMessage());
    }

    @Test
    void createRejectsUnknownSupplier() {
        when(payableMapper.selectSupplierBrief(SUPPLIER_ID)).thenReturn(null);
        BizException error = assertThrows(BizException.class, () -> service.create(
                request("FP014", LocalDate.now(), new BigDecimal("13"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("100.00"))),
                "admin"));
        assertEquals("供应商不存在，请刷新后重试", error.getMessage());
    }

    @Test
    void createRejectsMissingReceipt() {
        when(queryMapper.selectReceiptAmounts(anyList())).thenReturn(List.of());
        BizException error = assertThrows(BizException.class, () -> service.create(
                request("FP015", LocalDate.now(), new BigDecimal("13"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("100.00"))),
                "admin"));
        assertTrue(error.getMessage().contains("到货单不存在或已删除"));
    }

    @Test
    void createRejectsWhenConcurrentInvoiceWinsTheRace() {
        // 预检时 0 已开票，插入后二次校验发现累计已超（模拟并发）
        when(queryMapper.selectReceiptAmounts(anyList()))
                .thenReturn(List.of(new ReceiptAmountRow(RECEIPT_ID, RECEIPT_NO, SUPPLIER_ID,
                        new BigDecimal("1200.00"), BigDecimal.ZERO, 0)))
                .thenReturn(List.of(new ReceiptAmountRow(RECEIPT_ID, RECEIPT_NO, SUPPLIER_ID,
                        new BigDecimal("1200.00"), new BigDecimal("1200.50"), 0)));
        BizException error = assertThrows(BizException.class, () -> service.create(
                request("FP016", LocalDate.now(), new BigDecimal("13"),
                        new PurchaseInvoiceRequests.Item(RECEIPT_ID, new BigDecimal("1200.00"))),
                "admin"));
        assertTrue(error.getMessage().contains("已超出待开票额"));
    }

    // ---------- 作废 ----------

    @Test
    void voidWritesStatusReasonAndOperator() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        when(invoiceMapper.update(any(), any())).thenReturn(1);
        when(itemMapper.selectList(any())).thenReturn(List.of());

        PurchaseInvoiceViews.Detail detail = service.voidInvoice(3L,
                new PurchaseInvoiceRequests.Void("发票号开错"), "admin");

        verify(invoiceMapper).update(any(), any());
        assertEquals("FP001", detail.invoice().invoiceNo());
    }

    @Test
    void voidIsIdempotentOnAlreadyVoided() {
        PurchaseInvoice voided = invoice(3L, PurchaseInvoice.VOIDED);
        voided.setVoidReason("前次原因");
        when(invoiceMapper.selectById(3L)).thenReturn(voided);
        when(itemMapper.selectList(any())).thenReturn(List.of());

        PurchaseInvoiceViews.Detail detail = service.voidInvoice(3L,
                new PurchaseInvoiceRequests.Void("再次作废"), "admin");

        verify(invoiceMapper, never()).update(any(), any());
        assertEquals("已作废", detail.invoice().statusLabel());
        assertEquals("前次原因", detail.voidReason());
    }

    @Test
    void voidRejectsBlankReason() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        BizException error = assertThrows(BizException.class, () -> service.voidInvoice(3L,
                new PurchaseInvoiceRequests.Void("  "), "admin"));
        assertEquals("请填写作废原因", error.getMessage());
    }

    @Test
    void detailRejectsMissingInvoice() {
        when(invoiceMapper.selectById(anyLong())).thenReturn(null);
        BizException error = assertThrows(BizException.class, () -> service.detail(99L));
        assertEquals("发票不存在，请刷新后重试", error.getMessage());
    }

    // ---------- 详情 ----------

    @Test
    void detailComputesOpenBeforeAndDiffAfter() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        PurchaseInvoiceItem item = new PurchaseInvoiceItem();
        item.setId(7L);
        item.setInvoiceId(3L);
        item.setReceiptId(RECEIPT_ID);
        item.setReceiptNo(RECEIPT_NO);
        item.setInvoiceAmount(new BigDecimal("600.00"));
        item.setSortNo(1);
        when(itemMapper.selectList(any())).thenReturn(List.of(item));
        when(queryMapper.selectReceiptAmounts(anyList())).thenReturn(List.of(
                new ReceiptAmountRow(RECEIPT_ID, RECEIPT_NO, SUPPLIER_ID, new BigDecimal("1200.00"),
                        new BigDecimal("600.00"), 0)));

        PurchaseInvoiceViews.Detail detail = service.detail(3L);

        PurchaseInvoiceViews.Line line = detail.items().get(0);
        // 本票之前这张到货单一分没开过：待开 = 1200；开完 600 后还欠 600（价差 −600）
        assertEquals(0, new BigDecimal("1200.00").compareTo(line.openBefore()));
        assertEquals(0, new BigDecimal("-600.00").compareTo(line.diffAfter()));
    }

    @Test
    void detailLeavesAmountsNullWhenCostMissing() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        PurchaseInvoiceItem item = new PurchaseInvoiceItem();
        item.setId(8L);
        item.setInvoiceId(3L);
        item.setReceiptId(RECEIPT_ID);
        item.setReceiptNo(RECEIPT_NO);
        item.setInvoiceAmount(new BigDecimal("100.00"));
        when(itemMapper.selectList(any())).thenReturn(List.of(item));
        when(queryMapper.selectReceiptAmounts(anyList())).thenReturn(List.of(
                new ReceiptAmountRow(RECEIPT_ID, RECEIPT_NO, SUPPLIER_ID, null, BigDecimal.ZERO, 1)));

        PurchaseInvoiceViews.Line line = service.detail(3L).items().get(0);
        assertNull(line.payableAmount());
        assertNull(line.openBefore());
        assertNull(line.diffAfter());
    }

    // ---------- 汇总 / 清单 ----------

    @Test
    void summaryDefaultsToCurrentMonthAndFillsOpenTotals() {
        when(queryMapper.selectSummary(any(), any()))
                .thenReturn(new InvoiceSummaryRow(5L, new BigDecimal("6000.00"),
                        new BigDecimal("780.00"), new BigDecimal("6780.00")));
        when(queryMapper.selectReceiptCount(any(), any())).thenReturn(8L);
        when(queryMapper.openReceiptTotals(null, null))
                .thenReturn(new OpenReceiptTotalsRow(3L, new BigDecimal("2400.00"), 1L));
        when(queryMapper.countDiffReceipts(null)).thenReturn(1L);
        when(queryMapper.sumDiffAmount(null)).thenReturn(new BigDecimal("-0.02"));

        PurchaseInvoiceViews.Summary summary = service.summary(null, null);

        assertEquals(5L, summary.invoiceCount());
        assertEquals(0, new BigDecimal("6780.00").compareTo(summary.totalAmount()));
        assertEquals(8L, summary.receiptCount());
        assertEquals(3L, summary.openReceiptCount());
        assertEquals(1L, summary.pendingCostCount());
        assertEquals(0, new BigDecimal("-0.02").compareTo(summary.diffAmount()));
    }

    @Test
    void summaryRejectsReversedRange() {
        assertThrows(BizException.class, () -> service.summary("2026-12-31", "2026-12-01"));
    }

    @Test
    void openReceiptsClampsLimitAndMapsRows() {
        when(queryMapper.selectOpenReceipts(any(), any(), anyInt())).thenReturn(List.of(
                new OpenReceiptRow(RECEIPT_ID, RECEIPT_NO, LocalDateTime.now(), SUPPLIER_ID,
                        "华东数码供应链", new BigDecimal("1200.00"), new BigDecimal("600.00"),
                        new BigDecimal("600.00"), 0)));
        when(queryMapper.openReceiptTotals(any(), any()))
                .thenReturn(new OpenReceiptTotalsRow(1L, new BigDecimal("600.00"), 0L));

        PurchaseInvoiceViews.OpenReceipts result = service.openReceipts(SUPPLIER_ID, null, 999);

        ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
        verify(queryMapper).selectOpenReceipts(any(), any(), limit.capture());
        assertEquals(200, limit.getValue());
        assertEquals(1, result.records().size());
        assertEquals(0, new BigDecimal("600.00").compareTo(result.records().get(0).openAmount()));
        assertEquals(1L, result.totals().receiptCount());
    }

    // ---------- 列表 / 导出 ----------

    @Test
    void listMapsRowsAndKeepsVoidedStatus() {
        Page<PurchaseInvoice> page = new Page<>(1, 20);
        page.setRecords(List.of(invoice(3L, PurchaseInvoice.ACTIVE), invoice(4L, PurchaseInvoice.VOIDED)));
        page.setTotal(2);
        when(invoiceMapper.selectPage(any(), any())).thenReturn(page);

        var result = service.list(SUPPLIER_ID, null, null, null, null, 1, 20);

        assertEquals(2, result.getRecords().size());
        assertEquals("有效", result.getRecords().get(0).statusLabel());
        assertEquals("已作废", result.getRecords().get(1).statusLabel());
    }

    @Test
    void listRejectsInvalidStatus() {
        assertThrows(BizException.class, () -> service.list(null, 9, null, null, null, 1, 20));
    }

    @Test
    void listRejectsTooLongKeyword() {
        assertThrows(BizException.class, () -> service.list(null, null, null, null, "x".repeat(33), 1, 20));
    }

    @Test
    void parseDateRejectsIllegalText() {
        BizException error = assertThrows(BizException.class,
                () -> PurchaseInvoiceService.parseDate("2026/12/01"));
        assertEquals("日期格式不正确", error.getMessage());
        assertNull(PurchaseInvoiceService.parseDate("  "));
    }

    @Test
    void exportRejectsTooManyRows() {
        when(invoiceMapper.selectCount(any())).thenReturn(5001L);
        BizException error = assertThrows(BizException.class,
                () -> service.export(null, null, null, null, null));
        assertTrue(error.getMessage().contains("导出最多 5000 行"));
    }

    @Test
    void exportWritesBomHeaderAndJoinedReceiptNos() {
        when(invoiceMapper.selectCount(any())).thenReturn(1L);
        when(invoiceMapper.selectList(any())).thenReturn(List.of(invoice(3L, PurchaseInvoice.ACTIVE)));
        PurchaseInvoiceItem item = new PurchaseInvoiceItem();
        item.setInvoiceId(3L);
        item.setReceiptNo(RECEIPT_NO);
        item.setSortNo(1);
        PurchaseInvoiceItem second = new PurchaseInvoiceItem();
        second.setInvoiceId(3L);
        second.setReceiptNo("RR20261228000002");
        second.setSortNo(2);
        when(itemMapper.selectList(any())).thenReturn(List.of(item, second));

        String csv = new String(service.export(null, null, null, null, null), StandardCharsets.UTF_8);

        assertTrue(csv.startsWith(CsvCodec.BOM));
        assertTrue(csv.contains("invoiceNo,supplierName,invoiceDate,amount,redAmount,netAmount,taxRate,taxAmount,"
                + "totalAmount,itemCount,status,createdBy,remark,receiptNos"));
        assertTrue(csv.contains(RECEIPT_NO + ";RR20261228000002"));
        assertTrue(csv.contains("有效"));
    }

    // ---------- 红冲（M82） ----------

    @Test
    void redRejectsVoidedInvoice() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.VOIDED));

        BizException error = assertThrows(BizException.class, () -> service.red(3L,
                redRequest("HZ001", "100.00", redLine(7L, "100.00")), "admin"));

        assertTrue(error.getMessage().contains("只有有效发票可以登记红冲"));
        verify(itemMapper, never()).addRedAmount(anyLong(), any());
    }

    @Test
    void redRejectsItemOfAnotherInvoice() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        when(itemMapper.selectByInvoice(3L)).thenReturn(List.of(blueItem(7L, "600.00", null)));

        BizException error = assertThrows(BizException.class, () -> service.red(3L,
                redRequest("HZ001", "100.00", redLine(8L, "100.00")), "admin"));

        assertTrue(error.getMessage().contains("该明细行不属于这张发票"));
    }

    @Test
    void redRejectsDuplicateItem() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        when(itemMapper.selectByInvoice(3L)).thenReturn(List.of(blueItem(7L, "600.00", null)));

        BizException error = assertThrows(BizException.class, () -> service.red(3L,
                redRequest("HZ001", "200.00", redLine(7L, "100.00"), redLine(7L, "100.00")), "admin"));

        assertTrue(error.getMessage().contains("重复出现"));
    }

    @Test
    void redRejectsNonPositiveAmount() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        when(itemMapper.selectByInvoice(3L)).thenReturn(List.of(blueItem(7L, "600.00", null)));

        BizException error = assertThrows(BizException.class, () -> service.red(3L,
                redRequest("HZ001", "0.00", redLine(7L, "0.00")), "admin"));

        assertTrue(error.getMessage().contains("红冲额必须大于 0"));
    }

    @Test
    void redRejectsAmountOverRemainingCap() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        // 本行开票 600、已冲 500 → 还可冲 100，本次 150 超了
        when(itemMapper.selectByInvoice(3L)).thenReturn(List.of(blueItem(7L, "600.00", "500.00")));

        BizException error = assertThrows(BizException.class, () -> service.red(3L,
                redRequest("HZ001", "150.00", redLine(7L, "150.00")), "admin"));

        assertTrue(error.getMessage().contains("还可冲 100.00 元"));
    }

    @Test
    void redRejectsEmptyItems() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        when(itemMapper.selectByInvoice(3L)).thenReturn(List.of(blueItem(7L, "600.00", null)));

        BizException error = assertThrows(BizException.class, () -> service.red(3L,
                redRequest("HZ001", "100.00"), "admin"));

        assertEquals("请至少填写一行红冲明细", error.getMessage());
    }

    @Test
    void redRejectsHeadAmountMismatch() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        when(itemMapper.selectByInvoice(3L)).thenReturn(List.of(blueItem(7L, "600.00", null)));

        BizException error = assertThrows(BizException.class, () -> service.red(3L,
                redRequest("HZ001", "120.00", redLine(7L, "100.00")), "admin"));

        assertTrue(error.getMessage().contains("红冲金额与明细合计不一致"));
    }

    @Test
    void redRejectsBadRedInvoiceNoLength() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        when(itemMapper.selectByInvoice(3L)).thenReturn(List.of(blueItem(7L, "600.00", null)));

        BizException shortNo = assertThrows(BizException.class, () -> service.red(3L,
                redRequest("H", "100.00", redLine(7L, "100.00")), "admin"));
        assertEquals("红字发票号 2~64 字", shortNo.getMessage());

        String longNo = "H".repeat(65);
        BizException longError = assertThrows(BizException.class, () -> service.red(3L,
                redRequest(longNo, "100.00", redLine(7L, "100.00")), "admin"));
        assertEquals("红字发票号 2~64 字", longError.getMessage());
    }

    @Test
    void redRejectsRepeatedRedInvoiceNo() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        when(itemMapper.selectByInvoice(3L)).thenReturn(List.of(blueItem(7L, "600.00", null)));
        when(redMapper.countRedInvoiceNo(SUPPLIER_ID, "HZ001", null)).thenReturn(1L);

        BizException error = assertThrows(BizException.class, () -> service.red(3L,
                redRequest("HZ001", "100.00", redLine(7L, "100.00")), "admin"));

        assertTrue(error.getMessage().contains("已有同号红字发票"));
    }

    @Test
    void redRejectsFutureRedDate() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        when(itemMapper.selectByInvoice(3L)).thenReturn(List.of(blueItem(7L, "600.00", null)));

        BizException error = assertThrows(BizException.class, () -> service.red(3L,
                new PurchaseInvoiceRequests.Red(new BigDecimal("100.00"), "HZ001",
                        LocalDate.now().plusDays(1), "金额开错，重开", null, List.of(redLine(7L, "100.00"))),
                "admin"));

        assertEquals("红冲日期不能晚于今天", error.getMessage());
    }

    @Test
    void redRejectsRedDateBeforeInvoiceDate() {
        PurchaseInvoice invoice = invoice(3L, PurchaseInvoice.ACTIVE);
        invoice.setInvoiceDate(LocalDate.now().minusDays(3));
        when(invoiceMapper.selectById(3L)).thenReturn(invoice);
        when(itemMapper.selectByInvoice(3L)).thenReturn(List.of(blueItem(7L, "600.00", null)));

        BizException error = assertThrows(BizException.class, () -> service.red(3L,
                new PurchaseInvoiceRequests.Red(new BigDecimal("100.00"), "HZ001",
                        LocalDate.now().minusDays(5), "金额开错，重开", null, List.of(redLine(7L, "100.00"))),
                "admin"));

        assertTrue(error.getMessage().contains("不能早于原票开票日期"));
    }

    @Test
    void redWritesHeadAndLines() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        when(itemMapper.selectByInvoice(3L)).thenReturn(List.of(blueItem(7L, "600.00", null),
                blueItem(8L, "100.00", null)));
        when(itemMapper.addRedAmount(anyLong(), any())).thenReturn(1);
        when(redMapper.countRedInvoiceNo(any(), any(), any())).thenReturn(0L);
        when(redMapper.selectCount(any())).thenReturn(0L);
        when(redMapper.insert(any(PurchaseInvoiceRed.class))).thenAnswer(inv -> {
            inv.<PurchaseInvoiceRed>getArgument(0).setId(20L);
            return 1;
        });
        when(itemMapper.selectList(any())).thenReturn(List.of(blueItem(7L, "600.00", "200.00"),
                blueItem(8L, "100.00", "50.00")));

        PurchaseInvoiceViews.Detail detail = service.red(3L,
                redRequest("HZ2026123000123", "250.00", redLine(7L, "200.00"), redLine(8L, "50.00")), "admin");

        ArgumentCaptor<PurchaseInvoiceRed> redCaptor = ArgumentCaptor.forClass(PurchaseInvoiceRed.class);
        verify(redMapper).insert(redCaptor.capture());
        PurchaseInvoiceRed red = redCaptor.getValue();
        assertTrue(red.getRedNo().startsWith("PH"));
        // PH + yyyyMMdd(8) + 6 位序号 = 16
        assertEquals(16, red.getRedNo().length());
        assertEquals(3L, red.getInvoiceId());
        assertEquals("FP001", red.getInvoiceNo());
        assertEquals("HZ2026123000123", red.getRedInvoiceNo());
        assertEquals(0, new BigDecimal("250.00").compareTo(red.getAmount()));
        assertEquals(0, new BigDecimal("13").compareTo(red.getTaxRate()));
        // 税额走 taxOf：250 × 13 / 100 = 32.50
        assertEquals(0, new BigDecimal("32.50").compareTo(red.getTaxAmount()));
        assertEquals(2, red.getItemCount());
        assertEquals("金额开错，重开", red.getReason());
        assertEquals("admin", red.getCreatedBy());
        assertEquals(LocalDate.now(), red.getRedDate());

        ArgumentCaptor<PurchaseInvoiceRedItem> rowCaptor = ArgumentCaptor.forClass(PurchaseInvoiceRedItem.class);
        verify(redItemMapper, times(2)).insert(rowCaptor.capture());
        List<PurchaseInvoiceRedItem> rows = rowCaptor.getAllValues();
        assertEquals(7L, rows.get(0).getInvoiceItemId());
        assertEquals(0, new BigDecimal("200.00").compareTo(rows.get(0).getAmount()));
        assertEquals(1, rows.get(0).getSortNo());
        assertEquals(20L, rows.get(0).getRedId());
        assertEquals(8L, rows.get(1).getInvoiceItemId());
        assertEquals(2, rows.get(1).getSortNo());
        // 详情按明细 red_amount 汇总成净票额
        assertEquals(0, new BigDecimal("250.00").compareTo(detail.invoice().redAmount()));
        assertEquals(0, new BigDecimal("950.00").compareTo(detail.invoice().netAmount()));
        assertEquals("部分红冲", detail.invoice().redStatusLabel());
    }

    @Test
    void redFailsWhenRowCapTakenConcurrently() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        when(itemMapper.selectByInvoice(3L)).thenReturn(List.of(blueItem(7L, "600.00", null),
                blueItem(8L, "100.00", null)));
        // 第一行抢到、第二行被并发占满
        when(itemMapper.addRedAmount(anyLong(), any())).thenReturn(1, 0);

        BizException error = assertThrows(BizException.class, () -> service.red(3L,
                redRequest("HZ001", "150.00", redLine(7L, "100.00"), redLine(8L, "50.00")), "admin"));

        assertTrue(error.getMessage().contains("额度已被占用"));
        verify(redMapper, never()).insert(any(PurchaseInvoiceRed.class));
    }

    @Test
    void redUsesRemainingCapOnSecondRed() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        // 第一次已冲 500，本次只冲剩下的 100
        when(itemMapper.selectByInvoice(3L)).thenReturn(List.of(blueItem(7L, "600.00", "500.00")));
        when(itemMapper.addRedAmount(7L, new BigDecimal("100.00"))).thenReturn(1);
        when(redMapper.countRedInvoiceNo(any(), any(), any())).thenReturn(0L);
        when(redMapper.selectCount(any())).thenReturn(0L);
        when(itemMapper.selectList(any())).thenReturn(List.of(blueItem(7L, "600.00", "600.00")));

        PurchaseInvoiceViews.Detail detail = service.red(3L,
                redRequest("HZ002", "100.00", redLine(7L, "100.00")), "admin");

        verify(itemMapper).addRedAmount(7L, new BigDecimal("100.00"));
        assertEquals(0, new BigDecimal("600.00").compareTo(detail.invoice().redAmount()));
        // 这一行已冲满，可再冲 0；整票层面另有未覆盖的额度，所以仍是部分红冲
        assertEquals(0, BigDecimal.ZERO.compareTo(detail.items().get(0).redCap()));
        assertEquals("部分红冲", detail.invoice().redStatusLabel());
    }

    @Test
    void redNoSkipsExistingSequence() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        when(itemMapper.selectByInvoice(3L)).thenReturn(List.of(blueItem(7L, "600.00", null)));
        when(itemMapper.addRedAmount(anyLong(), any())).thenReturn(1);
        when(redMapper.countRedInvoiceNo(any(), any(), any())).thenReturn(0L);
        // 当日已有一张（序号 000001 被占 → seq=2），首个候选 000002 撞号、000003 可用
        when(redMapper.selectCount(any())).thenReturn(1L, 1L, 0L);
        ArgumentCaptor<PurchaseInvoiceRed> captor = ArgumentCaptor.forClass(PurchaseInvoiceRed.class);
        when(itemMapper.selectList(any())).thenReturn(List.of(blueItem(7L, "600.00", "50.00")));

        service.red(3L, redRequest("HZ003", "50.00", redLine(7L, "50.00")), "admin");

        verify(redMapper).insert(captor.capture());
        String prefix = "PH" + LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd"));
        assertEquals(prefix + "000003", captor.getValue().getRedNo());
    }

    @Test
    void redsRejectsMissingInvoice() {
        when(invoiceMapper.selectById(anyLong())).thenReturn(null);
        BizException error = assertThrows(BizException.class, () -> service.reds(99L));
        assertEquals("发票不存在，请刷新后重试", error.getMessage());
    }

    @Test
    void redsMapsHeadsAndLines() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        when(redMapper.selectByInvoice(3L)).thenReturn(List.of(new PurchaseInvoiceRedRow(20L, "PH001", "FP001",
                "华东数码供应链", "HZ001", LocalDate.now(), new BigDecimal("100.00"), new BigDecimal("13"),
                new BigDecimal("13.00"), 1, "金额开错，重开", null, "admin", LocalDateTime.now()),
                new PurchaseInvoiceRedRow(21L, "PH002", "FP001",
                        "华东数码供应链", "HZ002", LocalDate.now(), new BigDecimal("50.00"), new BigDecimal("13"),
                        new BigDecimal("6.50"), 1, "再冲一次", "备注", "admin", LocalDateTime.now())));
        when(redMapper.selectItems(List.of(20L, 21L))).thenReturn(List.of(
                new RedItemRow(20L, RECEIPT_NO, new BigDecimal("100.00")),
                new RedItemRow(21L, RECEIPT_NO, new BigDecimal("50.00"))));

        List<PurchaseInvoiceViews.Red> reds = service.reds(3L);

        assertEquals(2, reds.size());
        assertEquals("PH001", reds.get(0).redNo());
        assertEquals(0, new BigDecimal("13.00").compareTo(reds.get(0).taxAmount()));
        assertEquals(1, reds.get(0).items().size());
        assertEquals(RECEIPT_NO, reds.get(0).items().get(0).receiptNo());
        assertEquals(0, new BigDecimal("50.00").compareTo(reds.get(1).items().get(0).amount()));
    }

    @Test
    void redsReturnsEmptyWhenNoRed() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        when(redMapper.selectByInvoice(3L)).thenReturn(List.of());

        assertTrue(service.reds(3L).isEmpty());
        verify(redMapper, never()).selectItems(anyList());
    }

    @Test
    void detailExposesNetAfterRed() {
        when(invoiceMapper.selectById(3L)).thenReturn(invoice(3L, PurchaseInvoice.ACTIVE));
        PurchaseInvoiceItem item = blueItem(7L, "1200.00", "100.00");
        item.setInvoiceAmount(new BigDecimal("600.00"));
        when(itemMapper.selectList(any())).thenReturn(List.of(item));
        when(queryMapper.selectReceiptAmounts(anyList())).thenReturn(List.of(
                new ReceiptAmountRow(RECEIPT_ID, RECEIPT_NO, SUPPLIER_ID, new BigDecimal("1200.00"),
                        new BigDecimal("600.00"), 0)));
        when(queryMapper.selectInvoicePaid(List.of(3L)))
                .thenReturn(List.of(new InvoicePaidRow(3L, new BigDecimal("700.00"))));

        PurchaseInvoiceViews.Detail detail = service.detail(3L);

        assertEquals(0, new BigDecimal("1100.00").compareTo(detail.invoice().netAmount()));
        assertEquals(PurchaseInvoiceViews.RED_PARTIAL, detail.invoice().redStatus());
        assertEquals("部分红冲", detail.invoice().redStatusLabel());
        // 已付 700 < 净票额 1100，还没超付
        assertEquals(0, BigDecimal.ZERO.compareTo(detail.invoice().overPaid()));
        assertEquals(0, new BigDecimal("100.00").compareTo(detail.items().get(0).redAmount()));
        assertEquals(0, new BigDecimal("500.00").compareTo(detail.items().get(0).redCap()));
    }

    @Test
    void netAmountClampsAtZeroAndRedStatusHasThreeStates() {
        assertEquals(0, BigDecimal.ZERO.compareTo(PurchaseInvoiceViews.netAmountOf(null, null)));
        assertEquals(0, BigDecimal.ZERO.compareTo(
                PurchaseInvoiceViews.netAmountOf(new BigDecimal("100.00"), new BigDecimal("120.00"))));
        assertEquals(0, new BigDecimal("40.00").compareTo(
                PurchaseInvoiceViews.netAmountOf(new BigDecimal("100.00"), new BigDecimal("60.00"))));

        assertEquals(PurchaseInvoiceViews.RED_NONE, PurchaseInvoiceViews.redStatusOf(
                new BigDecimal("100.00"), null));
        assertEquals(PurchaseInvoiceViews.RED_PARTIAL, PurchaseInvoiceViews.redStatusOf(
                new BigDecimal("100.00"), new BigDecimal("40.00")));
        assertEquals(PurchaseInvoiceViews.RED_FULL, PurchaseInvoiceViews.redStatusOf(
                new BigDecimal("100.00"), new BigDecimal("100.00")));
        assertEquals("未红冲", PurchaseInvoiceViews.redStatusLabelOf(PurchaseInvoiceViews.RED_NONE));
    }

    @Test
    void overPaidSurfacesOnlyAfterRed() {
        assertEquals(0, BigDecimal.ZERO.compareTo(PurchaseInvoiceViews.overPaidOf(null, null)));
        assertEquals(0, BigDecimal.ZERO.compareTo(
                PurchaseInvoiceViews.overPaidOf(new BigDecimal("500.00"), new BigDecimal("600.00"))));
        assertEquals(0, new BigDecimal("100.00").compareTo(
                PurchaseInvoiceViews.overPaidOf(new BigDecimal("700.00"), new BigDecimal("600.00"))));
    }

    // ---------- 构造 ----------

    private static PurchaseInvoiceRequests.Red redRequest(String redInvoiceNo, String amount,
                                                         PurchaseInvoiceRequests.RedItem... items) {
        return new PurchaseInvoiceRequests.Red(new BigDecimal(amount), redInvoiceNo, null,
                "金额开错，重开", null, List.of(items));
    }

    private static PurchaseInvoiceRequests.RedItem redLine(Long invoiceItemId, String amount) {
        return new PurchaseInvoiceRequests.RedItem(invoiceItemId, new BigDecimal(amount));
    }

    /** 蓝字明细行：{@code redAmount} 为 null 表示从未红冲过。 */
    private static PurchaseInvoiceItem blueItem(Long id, String invoiceAmount, String redAmount) {
        PurchaseInvoiceItem item = new PurchaseInvoiceItem();
        item.setId(id);
        item.setInvoiceId(3L);
        item.setReceiptId(30 + id);
        item.setReceiptNo("RR2026122800000" + id);
        item.setInvoiceAmount(new BigDecimal(invoiceAmount));
        item.setRedAmount(redAmount == null ? null : new BigDecimal(redAmount));
        item.setSortNo(id.intValue() - 6);
        return item;
    }

    private static PurchaseInvoiceRequests.Create request(String invoiceNo, LocalDate date, BigDecimal rate,
                                                          PurchaseInvoiceRequests.Item... items) {
        return new PurchaseInvoiceRequests.Create(SUPPLIER_ID, invoiceNo, date, rate, null, List.of(items));
    }

    private static PurchaseInvoice invoice(Long id, int status) {
        PurchaseInvoice invoice = new PurchaseInvoice();
        invoice.setId(id);
        invoice.setInvoiceNo("FP001");
        invoice.setSupplierId(SUPPLIER_ID);
        invoice.setSupplierName("华东数码供应链");
        invoice.setInvoiceDate(LocalDate.now());
        invoice.setAmount(new BigDecimal("1200.00"));
        invoice.setTaxRate(new BigDecimal("13"));
        invoice.setTaxAmount(new BigDecimal("156.00"));
        invoice.setTotalAmount(new BigDecimal("1356.00"));
        invoice.setItemCount(1);
        invoice.setStatus(status);
        invoice.setCreatedBy("admin");
        invoice.setCreatedAt(LocalDateTime.now());
        return invoice;
    }
}
