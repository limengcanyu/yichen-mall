package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.trade.dto.OrderInvoiceRequests;
import com.yichen.mall.trade.dto.OrderInvoiceViews;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderInvoice;
import com.yichen.mall.trade.mapper.OrderInvoiceMapper;
import com.yichen.mall.trade.mapper.OrderInvoiceQueryMapper;
import com.yichen.mall.trade.mapper.OrderInvoiceRedMapper;
import com.yichen.mall.trade.mapper.OrderInvoiceRedRow;
import com.yichen.mall.trade.mapper.OrderInvoiceSummaryRow;
import com.yichen.mall.trade.mapper.OrderMapper;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 订单开票（M78）：可开票金额＝实付净额（含运费）、同订单一张有效申请、状态机条件更新、
 * 开票时金额比对、抬头/税号/邮箱/类型校验、导出 12 列与 5000 行上限。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OrderInvoiceServiceTest {

    private static final long USER_ID = 7L;
    private static final long ORDER_ID = 21L;
    private static final String ORDER_NO = "YC20261230000001";

    @Mock
    private OrderMapper orderMapper;

    @Mock
    private OrderInvoiceMapper invoiceMapper;

    @Mock
    private OrderInvoiceRedMapper redMapper;

    @Mock
    private OrderInvoiceQueryMapper queryMapper;

    private OrderInvoiceService service;

    /** Lambda 包装器需要实体元数据缓存；纯单测无 Spring 容器，手动初始化。 */
    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, OrderInvoice.class);
    }

    @BeforeEach
    void setUp() {
        service = new OrderInvoiceService(orderMapper, invoiceMapper, redMapper, queryMapper, new CsvCodec());
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(3, "100.00", "0.00", "0.00"));
        when(invoiceMapper.selectCount(any())).thenReturn(0L);
        when(invoiceMapper.insert(any(OrderInvoice.class))).thenAnswer(inv -> {
            inv.<OrderInvoice>getArgument(0).setId(31L);
            return 1;
        });
        when(invoiceMapper.update(any(), any())).thenReturn(1);
        when(invoiceMapper.selectForUpdate(any())).thenAnswer(inv -> invoice(OrderInvoice.STATUS_ISSUED));
        when(orderMapper.selectBatchIds(any())).thenReturn(List.of(order(3, "100.00", "0.00", "0.00")));
        when(queryMapper.selectRedTotals(any())).thenReturn(List.of());
        when(queryMapper.countPendingRed()).thenReturn(0L);
        when(queryMapper.sumRedAmount(any(), any())).thenReturn(new BigDecimal("0.00"));
        when(redMapper.selectList(any())).thenReturn(List.of());
        when(redMapper.selectCount(any())).thenReturn(0L);
        when(redMapper.insert(any(com.yichen.mall.trade.entity.OrderInvoiceRed.class))).thenAnswer(inv -> {
            inv.<com.yichen.mall.trade.entity.OrderInvoiceRed>getArgument(0).setId(41L);
            return 1;
        });
        when(invoiceMapper.selectPage(any(), any())).thenAnswer(inv -> {
            Page<OrderInvoice> page = inv.getArgument(0);
            page.setRecords(List.of(invoice(OrderInvoice.STATUS_ISSUED)));
            page.setTotal(1);
            return page;
        });
    }

    // ---------- 可开票金额 ----------

    @Test
    void payableEqualsNetPaidAmount() {
        assertEquals(0, new BigDecimal("100.00").compareTo(
                OrderInvoiceService.payableOf(order(3, "100.00", "0.00", "0.00"))));
    }

    @Test
    void payableOfPartialRefundKeepsGoodsAndFreightSeparate() {
        assertEquals(0, new BigDecimal("70.00").compareTo(
                OrderInvoiceService.payableOf(order(3, "110.00", "30.00", "10.00"))));
    }

    @Test
    void payableOfFullRefundIsZeroNotNegative() {
        assertEquals(0, BigDecimal.ZERO.compareTo(
                OrderInvoiceService.payableOf(order(6, "100.00", "90.00", "10.00"))));
    }

    @Test
    void payableOfNullAmountsIsZero() {
        assertEquals(0, BigDecimal.ZERO.compareTo(OrderInvoiceService.payableOf(new Order())));
    }

    // ---------- 申请 ----------

    @Test
    void applySnapshotsNetAmountAndPendingStatus() {
        OrderInvoiceViews.View view = service.apply(USER_ID, ORDER_ID, apply(2, "杭州易宸科技有限公司",
                "91330100MA2AB3CD4E", "fin@yichen.dev", 2, null));

        assertEquals(31L, view.id());
        assertEquals(ORDER_NO, view.orderNo());
        assertEquals(OrderInvoice.STATUS_PENDING, view.status());
        assertEquals(0, new BigDecimal("100.00").compareTo(view.amount()));
        assertEquals("91330100MA2AB3CD4E", view.taxNo());
    }

    @Test
    void applyUppercasesTaxNoAndTrimsTitle() {
        ArgumentCaptor<OrderInvoice> captor = ArgumentCaptor.forClass(OrderInvoice.class);
        service.apply(USER_ID, ORDER_ID, apply(2, "  易宸科技  ", "91330100ma2ab3cd4e", "fin@yichen.dev", 1, "  加急 "));

        verify(invoiceMapper).insert(captor.capture());
        OrderInvoice saved = captor.getValue();
        assertEquals("易宸科技", saved.getTitle());
        assertEquals("91330100MA2AB3CD4E", saved.getTaxNo());
        assertEquals("加急", saved.getRemark());
        assertEquals(USER_ID, saved.getUserId());
        assertEquals(0, new BigDecimal("100.00").compareTo(saved.getAmount()));
    }

    @Test
    void applyRejectsMissingOrder() {
        BizException e = assertThrows(BizException.class, () -> service.apply(USER_ID, 999L,
                apply(1, "张三", null, "a@b.com", 1, null)));
        assertEquals("订单不存在", e.getMessage());
    }

    @Test
    void applyRejectsOtherUsersOrder() {
        BizException e = assertThrows(BizException.class, () -> service.apply(8L, ORDER_ID, apply(1, "张三", null,
                "a@b.com", 1, null)));
        assertEquals("订单不存在", e.getMessage());
    }

    @Test
    void applyRejectsUnpaidOrder() {
        Order order = order(0, "100.00", "0.00", "10.00");
        order.setPayTime(null);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
        BizException e = assertThrows(BizException.class, () -> service.apply(USER_ID, ORDER_ID,
                apply(1, "张三", null, "a@b.com", 1, null)));
        assertEquals("订单未支付，无法申请开票", e.getMessage());
    }

    @Test
    void applyRejectsRefundingOrder() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(5, "100.00", "0.00", "0.00"));
        BizException e = assertThrows(BizException.class, () -> service.apply(USER_ID, ORDER_ID,
                apply(1, "张三", null, "a@b.com", 1, null)));
        assertEquals("当前订单状态不支持申请开票", e.getMessage());
    }

    @Test
    void applyRejectsZeroPayable() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(1, "100.00", "100.00", "0.00"));
        BizException e = assertThrows(BizException.class, () -> service.apply(USER_ID, ORDER_ID,
                apply(1, "张三", null, "a@b.com", 1, null)));
        assertEquals("该订单可开票金额为 0，无法申请开票", e.getMessage());
    }

    @Test
    void applyRejectsDuplicateActiveApplication() {
        when(invoiceMapper.selectCount(any())).thenReturn(1L);
        BizException e = assertThrows(BizException.class, () -> service.apply(USER_ID, ORDER_ID,
                apply(1, "张三", null, "a@b.com", 1, null)));
        assertEquals("该订单已有一张待开票或已开票的申请，请勿重复提交", e.getMessage());
        verify(invoiceMapper, never()).insert(any(OrderInvoice.class));
    }

    @Test
    void applyRejectsUnknownTitleType() {
        assertMessage("抬头类型只能是 1（个人）或 2（企业）", 3, "张三", null, "a@b.com", 1);
    }

    @Test
    void applyRejectsBlankTitle() {
        assertMessage("请填写发票抬头", 1, "   ", null, "a@b.com", 1);
    }

    @Test
    void applyRejectsTooLongTitle() {
        assertMessage("发票抬头最多 64 字", 1, "名".repeat(65), null, "a@b.com", 1);
    }

    @Test
    void applyRejectsCompanyWithoutTaxNo() {
        assertMessage("企业抬头必须填写税号", 2, "易宸科技", " ", "a@b.com", 1);
    }

    @Test
    void applyRejectsBadTaxNoFormat() {
        assertMessage("税号格式不正确（15~20 位大写字母或数字）", 2, "易宸科技", "12345", "a@b.com", 1);
    }

    @Test
    void applyRejectsPersonalWithTaxNo() {
        assertMessage("个人抬头不需要税号", 1, "张三", "91330100MA2AB3CD4E", "a@b.com", 1);
    }

    @Test
    void applyRejectsBlankEmail() {
        assertMessage("请填写接收邮箱", 1, "张三", null, " ", 1);
    }

    @Test
    void applyRejectsTooLongEmail() {
        assertMessage("邮箱最多 128 字", 1, "张三", null, "a".repeat(125) + "@b.com", 1);
    }

    @Test
    void applyRejectsBadEmail() {
        assertMessage("邮箱格式不正确", 1, "张三", null, "a-b.com", 1);
    }

    @Test
    void applyRejectsUnknownInvoiceType() {
        assertMessage("发票类型只能是 1（电子普票）或 2（专票）", 1, "张三", null, "a@b.com", 9);
    }

    @Test
    void applyRejectsSpecialInvoiceForPersonal() {
        assertMessage("个人抬头只能开电子普通发票", 1, "张三", null, "a@b.com", 2);
    }

    @Test
    void applyRejectsTooLongRemark() {
        assertMessage("备注最多 200 字", 1, "张三", null, "a@b.com", 1, "备".repeat(201));
    }

    // ---------- 当前申请 / 我的记录 ----------

    @Test
    void currentReturnsNullWhenNoActiveApplication() {
        when(invoiceMapper.selectOne(any())).thenReturn(null);
        assertNull(service.current(USER_ID, ORDER_ID));
    }

    @Test
    void currentReturnsActiveApplication() {
        when(invoiceMapper.selectOne(any())).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        assertEquals(OrderInvoice.STATUS_PENDING, service.current(USER_ID, ORDER_ID).status());
    }

    @Test
    void pageMineMapsRecords() {
        PageResult<OrderInvoiceViews.View> page = service.pageMine(USER_ID, 1, 0, 0);
        assertEquals(1, page.getTotal());
        assertEquals(OrderInvoice.STATUS_ISSUED, page.getRecords().get(0).status());
    }

    @Test
    void pageMineRejectsBadStatus() {
        BizException e = assertThrows(BizException.class, () -> service.pageMine(USER_ID, 9, 1, 20));
        assertEquals("状态只能是 0（待开票）、1（已开票）、2（已驳回）或 3（已撤销）", e.getMessage());
    }

    // ---------- 撤销 ----------

    @Test
    void cancelMovesPendingToCanceled() {
        when(invoiceMapper.selectById(31L))
                .thenReturn(invoice(OrderInvoice.STATUS_PENDING), invoice(OrderInvoice.STATUS_CANCELED));
        when(invoiceMapper.update(any(), any())).thenReturn(1);
        OrderInvoiceViews.View view = service.cancel(USER_ID, 31L);
        assertEquals(OrderInvoice.STATUS_CANCELED, view.status());
    }

    @Test
    void cancelRejectsIssuedApplication() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_ISSUED));
        BizException e = assertThrows(BizException.class, () -> service.cancel(USER_ID, 31L));
        assertEquals("只有待开票的申请可以撤销", e.getMessage());
    }

    @Test
    void cancelRejectsMissingOrForeignApplication() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        BizException e = assertThrows(BizException.class, () -> service.cancel(8L, 31L));
        assertEquals("申请不存在，请刷新后重试", e.getMessage());
    }

    @Test
    void cancelReportsConcurrentStatusChange() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        when(invoiceMapper.update(any(), any())).thenReturn(0);
        BizException e = assertThrows(BizException.class, () -> service.cancel(USER_ID, 31L));
        assertEquals("申请状态已变化，请刷新后重试", e.getMessage());
    }

    // ---------- 管理端台账 / 汇总 / 详情 ----------

    @Test
    void adminPageRejectsTooLongKeyword() {
        BizException e = assertThrows(BizException.class, () -> service.adminPage(null,
                "k".repeat(33), null, null, 1, 20));
        assertEquals("关键词最多 32 字", e.getMessage());
    }

    @Test
    void adminPageRejectsBadDate() {
        BizException e = assertThrows(BizException.class, () -> service.adminPage(null, null, "2026-13-01",
                null, 1, 20));
        assertEquals("日期格式不正确", e.getMessage());
    }

    @Test
    void adminPageRejectsReversedRange() {
        BizException e = assertThrows(BizException.class, () -> service.adminPage(null, null, "2026-12-30",
                "2026-12-01", 1, 20));
        assertEquals("起始日期不能晚于结束日期", e.getMessage());
    }

    @Test
    void adminPageMapsRecords() {
        PageResult<OrderInvoiceViews.View> page = service.adminPage(1, "YC2026", "2026-12-01", "2026-12-30", 1, 20);
        assertEquals(1, page.getTotal());
        assertEquals(1, page.getRecords().size());
    }

    @Test
    void summaryNormalizesNullMoney() {
        when(queryMapper.summary(any(), any())).thenReturn(new OrderInvoiceSummaryRow(2, null, 3, null, 1));
        OrderInvoiceViews.Summary summary = service.summary(null, "2026-12-30");
        assertEquals(2, summary.pendingCount());
        assertEquals(0, BigDecimal.ZERO.compareTo(summary.pendingAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(summary.issuedAmount()));
    }

    @Test
    void summaryPassesHalfOpenRange() {
        when(queryMapper.summary(any(), any())).thenReturn(new OrderInvoiceSummaryRow(0, BigDecimal.ZERO, 0,
                BigDecimal.ZERO, 0));
        service.summary("2026-12-01", "2026-12-30");
        verify(queryMapper).summary(eq(LocalDateTime.of(2026, 12, 1, 0, 0)),
                eq(LocalDateTime.of(2026, 12, 31, 0, 0)));
    }

    @Test
    void summaryDefaultsToThisMonthWhenNoRange() {
        when(queryMapper.summary(any(), any())).thenReturn(new OrderInvoiceSummaryRow(0, BigDecimal.ZERO, 1,
                new BigDecimal("39.00"), 0));
        OrderInvoiceViews.Summary summary = service.summary(null, null);
        assertEquals(1, summary.issuedCount());
        LocalDate today = LocalDate.now();
        verify(queryMapper).summary(eq(today.withDayOfMonth(1).atStartOfDay()),
                eq(today.plusDays(1).atStartOfDay()));
    }

    @Test
    void detailExposesCurrentPayableAndOrderStatus() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        OrderInvoiceViews.Detail detail = service.detail(31L);
        assertEquals(0, new BigDecimal("100.00").compareTo(detail.payAmount()));
        assertEquals(0, new BigDecimal("100.00").compareTo(detail.payable()));
        assertEquals(3, detail.orderStatus());
        assertEquals("已完成", detail.orderStatusLabel());
    }

    @Test
    void detailRejectsMissingInvoice() {
        BizException e = assertThrows(BizException.class, () -> service.detail(31L));
        assertEquals("申请不存在，请刷新后重试", e.getMessage());
    }

    // ---------- 开票 ----------

    @Test
    void issueMovesPendingToIssued() {
        when(invoiceMapper.selectById(31L))
                .thenReturn(invoice(OrderInvoice.STATUS_PENDING), invoice(OrderInvoice.STATUS_ISSUED));
        OrderInvoiceViews.View view = service.issue(31L,
                new OrderInvoiceRequests.Issue("25312000000123456789", null, null,
                        "https://files.yichen.dev/invoice/a.pdf"), "admin");
        assertEquals(31L, view.id());
        verify(invoiceMapper).update(any(), any());
    }

    @Test
    void issueRejectsAmountMismatch() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(3, "100.00", "30.00", "0.00"));
        BizException e = assertThrows(BizException.class, () -> service.issue(31L,
                new OrderInvoiceRequests.Issue("25312000000123456789", null, null, null), "admin"));
        assertEquals("该订单已发生退款，可开票金额已变为 70.00 元，请让买家撤销后重新申请", e.getMessage());
    }

    @Test
    void issueRejectsRefundingOrder() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(5, "100.00", "0.00", "0.00"));
        BizException e = assertThrows(BizException.class, () -> service.issue(31L,
                new OrderInvoiceRequests.Issue("25312000000123456789", null, null, null), "admin"));
        assertEquals("该订单在退款中或已退款，无法开票", e.getMessage());
    }

    @Test
    void issueRejectsNonPendingApplication() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_ISSUED));
        BizException e = assertThrows(BizException.class, () -> service.issue(31L,
                new OrderInvoiceRequests.Issue("25312000000123456789", null, null, null), "admin"));
        assertEquals("申请状态已变化，请刷新后重试", e.getMessage());
    }

    @Test
    void issueRejectsBlankInvoiceNo() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        assertIssueMessage("请填写发票号", new OrderInvoiceRequests.Issue("  ", null, null, null));
    }

    @Test
    void issueRejectsTooLongInvoiceNo() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        assertIssueMessage("发票号最多 64 字", new OrderInvoiceRequests.Issue("N".repeat(65), null, null, null));
    }

    @Test
    void issueRejectsBadIssuedAt() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        assertIssueMessage("开票日期格式不正确",
                new OrderInvoiceRequests.Issue("N1", null, "2026-02-30", null));
    }

    @Test
    void issueRejectsFutureIssuedAt() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        assertIssueMessage("开票日期不能晚于今天",
                new OrderInvoiceRequests.Issue("N1", null, LocalDate.now().plusDays(1).toString(), null));
    }

    @Test
    void issueRejectsBadInvoiceUrl() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        assertIssueMessage("发票链接必须以 http:// 或 https:// 开头",
                new OrderInvoiceRequests.Issue("N1", null, null, "ftp://x"));
    }

    @Test
    void issueRejectsBadInvoiceType() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        assertIssueMessage("发票类型只能是 1（电子普票）或 2（专票）",
                new OrderInvoiceRequests.Issue("N1", 7, null, null));
    }

    @Test
    void issueReportsConcurrentStatusChange() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        when(invoiceMapper.update(any(), any())).thenReturn(0);
        BizException e = assertThrows(BizException.class, () -> service.issue(31L,
                new OrderInvoiceRequests.Issue("N1", null, null, null), "admin"));
        assertEquals("申请状态已变化，请刷新后重试", e.getMessage());
    }

    // ---------- 驳回 ----------

    @Test
    void rejectRecordsReason() {
        when(invoiceMapper.selectById(31L))
                .thenReturn(invoice(OrderInvoice.STATUS_PENDING), invoice(OrderInvoice.STATUS_REJECTED));
        assertEquals(OrderInvoice.STATUS_REJECTED,
                service.reject(31L, new OrderInvoiceRequests.Reject("抬头与税号不一致"), "admin").status());
        verify(invoiceMapper).update(any(), any());
    }

    @Test
    void rejectRejectsBlankReason() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        BizException e = assertThrows(BizException.class,
                () -> service.reject(31L, new OrderInvoiceRequests.Reject("  "), "admin"));
        assertEquals("请填写驳回原因", e.getMessage());
    }

    @Test
    void rejectRejectsTooLongReason() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        BizException e = assertThrows(BizException.class,
                () -> service.reject(31L, new OrderInvoiceRequests.Reject("原".repeat(101)), "admin"));
        assertEquals("驳回原因最多 100 字", e.getMessage());
    }

    @Test
    void rejectRejectsIssuedApplication() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_ISSUED));
        BizException e = assertThrows(BizException.class,
                () -> service.reject(31L, new OrderInvoiceRequests.Reject("重复申请"), "admin"));
        assertEquals("申请状态已变化，请刷新后重试", e.getMessage());
    }

    // ---------- 导出 ----------

    @Test
    void exportWritesFourteenColumnsWithBom() {
        when(invoiceMapper.selectList(any())).thenReturn(List.of(invoice(OrderInvoice.STATUS_ISSUED)));
        String csv = new String(service.export(null, null, null, null), StandardCharsets.UTF_8);
        assertTrue(csv.startsWith(CsvCodec.BOM));
        String header = csv.substring(CsvCodec.BOM.length()).split("\n")[0].trim();
        assertEquals("orderNo,statusLabel,titleTypeLabel,title,taxNo,email,invoiceTypeLabel,amount,redAmount,"
                + "redRemain,invoiceNo,issuedAt,createdAt,rejectReason", header);
        assertTrue(csv.contains("已开票"));
    }

    @Test
    void exportFillsRedColumnsFromRefundAndReds() {
        when(invoiceMapper.selectList(any())).thenReturn(List.of(invoice(OrderInvoice.STATUS_ISSUED)));
        when(orderMapper.selectBatchIds(any())).thenReturn(List.of(order(3, "100.00", "40.00", "0.00")));
        when(queryMapper.selectRedTotals(any())).thenReturn(List.of(new OrderInvoiceRedRow(31L,
                new BigDecimal("25.00"), 1)));
        String csv = new String(service.export(null, null, null, null), StandardCharsets.UTF_8);
        String line = csv.substring(CsvCodec.BOM.length()).split("\n")[1].trim();
        assertTrue(line.contains(",100.00,25.00,15.00,"));
    }

    @Test
    void exportRejectsMoreThanFiveThousandRows() {
        when(invoiceMapper.selectCount(any())).thenReturn(5001L);
        BizException e = assertThrows(BizException.class, () -> service.export(null, null, null, null));
        assertEquals("导出最多 5000 行，请缩小筛选范围", e.getMessage());
        verify(invoiceMapper, never()).selectList(any());
    }

    // ---------- 红冲额度口径（纯函数） ----------

    @Test
    void redCapTakesSmallerOfInvoiceAndRefunded() {
        assertEquals(0, new BigDecimal("30.00").compareTo(OrderInvoiceViews.redCapOf(new BigDecimal("100.00"),
                new BigDecimal("30.00"), BigDecimal.ZERO)));
        assertEquals(0, new BigDecimal("100.00").compareTo(OrderInvoiceViews.redCapOf(new BigDecimal("100.00"),
                new BigDecimal("300.00"), BigDecimal.ZERO)));
    }

    @Test
    void redCapSubtractsAlreadyRedAndNeverNegative() {
        assertEquals(0, new BigDecimal("10.00").compareTo(OrderInvoiceViews.redCapOf(new BigDecimal("100.00"),
                new BigDecimal("90.00"), new BigDecimal("80.00"))));
        assertEquals(0, BigDecimal.ZERO.compareTo(OrderInvoiceViews.redCapOf(new BigDecimal("100.00"),
                new BigDecimal("90.00"), new BigDecimal("200.00"))));
    }

    @Test
    void redStatusNeedsRefundAndIssuedInvoice() {
        assertEquals(OrderInvoiceViews.RED_NONE, OrderInvoiceViews.redStatusOf(OrderInvoice.STATUS_ISSUED,
                new BigDecimal("100.00"), BigDecimal.ZERO, BigDecimal.ZERO));
        assertEquals(OrderInvoiceViews.RED_NONE, OrderInvoiceViews.redStatusOf(OrderInvoice.STATUS_PENDING,
                new BigDecimal("100.00"), new BigDecimal("50.00"), BigDecimal.ZERO));
    }

    @Test
    void redStatusPendingWhenBalanceLeft() {
        assertEquals(OrderInvoiceViews.RED_PENDING, OrderInvoiceViews.redStatusOf(OrderInvoice.STATUS_ISSUED,
                new BigDecimal("100.00"), new BigDecimal("50.00"), new BigDecimal("20.00")));
        assertEquals("待红冲", OrderInvoiceViews.redStatusLabelOf(OrderInvoiceViews.RED_PENDING));
    }

    @Test
    void redStatusDoneWhenFullyRed() {
        assertEquals(OrderInvoiceViews.RED_DONE, OrderInvoiceViews.redStatusOf(OrderInvoice.STATUS_ISSUED,
                new BigDecimal("100.00"), new BigDecimal("50.00"), new BigDecimal("50.00")));
        assertEquals("已红冲", OrderInvoiceViews.redStatusLabelOf(OrderInvoiceViews.RED_DONE));
        assertEquals("无需红冲", OrderInvoiceViews.redStatusLabelOf(OrderInvoiceViews.RED_NONE));
    }

    // ---------- 登记红冲 ----------

    @Test
    void redRejectsMissingInvoice() {
        when(invoiceMapper.selectForUpdate(any())).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> service.red(31L, red("10.00", null, null), "admin"));
        assertEquals("申请不存在，请刷新后重试", e.getMessage());
    }

    @Test
    void redRejectsPendingInvoice() {
        when(invoiceMapper.selectForUpdate(any())).thenReturn(invoice(OrderInvoice.STATUS_PENDING));
        BizException e = assertThrows(BizException.class, () -> service.red(31L, red("10.00", null, null), "admin"));
        assertEquals("只有已开票的发票可以登记红冲", e.getMessage());
    }

    @Test
    void redRejectsOrderWithoutRefund() {
        BizException e = assertThrows(BizException.class, () -> service.red(31L, red("10.00", null, null), "admin"));
        assertEquals("该订单尚未发生退款，无需红冲", e.getMessage());
    }

    @Test
    void redRejectsWhenBalanceAlreadyZero() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(3, "100.00", "50.00", "0.00"));
        when(queryMapper.selectRedTotals(any())).thenReturn(List.of(new OrderInvoiceRedRow(31L,
                new BigDecimal("50.00"), 1)));
        BizException e = assertThrows(BizException.class, () -> service.red(31L, red("10.00", null, null), "admin"));
        assertEquals("该发票已按退款金额全部红冲，无剩余可红冲额度", e.getMessage());
    }

    @Test
    void redRejectsAmountAboveCap() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(3, "100.00", "30.00", "0.00"));
        BizException e = assertThrows(BizException.class, () -> service.red(31L, red("40.00", null, null), "admin"));
        assertEquals("可红冲 30.00 元，本次 40.00 元", e.getMessage());
        verify(redMapper, never()).insert(any(com.yichen.mall.trade.entity.OrderInvoiceRed.class));
    }

    @Test
    void redRejectsThreeDecimalAmount() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(3, "100.00", "50.00", "0.00"));
        BizException e = assertThrows(BizException.class, () -> service.red(31L, red("1.005", null, null), "admin"));
        assertEquals("红冲金额最多 2 位小数", e.getMessage());
    }

    @Test
    void redRejectsBadDate() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(3, "100.00", "50.00", "0.00"));
        BizException e = assertThrows(BizException.class, () -> service.red(31L, red("10.00", "2026-13-01", null),
                "admin"));
        assertEquals("红冲日期格式不正确", e.getMessage());
    }

    @Test
    void redRejectsFutureDate() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(3, "100.00", "50.00", "0.00"));
        String tomorrow = LocalDate.now().plusDays(1).toString();
        BizException e = assertThrows(BizException.class, () -> service.red(31L, red("10.00", tomorrow, null),
                "admin"));
        assertEquals("红冲日期不能晚于今天", e.getMessage());
    }

    @Test
    void redRejectsShortRedInvoiceNo() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(3, "100.00", "50.00", "0.00"));
        OrderInvoiceRequests.Red request = new OrderInvoiceRequests.Red(new BigDecimal("10.00"), "A", null,
                "订单退款红冲");
        BizException e = assertThrows(BizException.class, () -> service.red(31L, request, "admin"));
        assertEquals("红字发票号 2~64 字", e.getMessage());
    }

    @Test
    void redRejectsBlankReason() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(3, "100.00", "50.00", "0.00"));
        BizException e = assertThrows(BizException.class, () -> service.red(31L,
                new OrderInvoiceRequests.Red(new BigDecimal("10.00"), "24412000000987654321", null, "  "), "admin"));
        assertEquals("请填写红冲原因", e.getMessage());
    }

    @Test
    void redRecordsPartialAndKeepsTicketAmountAndStatus() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(3, "100.00", "50.00", "0.00"));
        ArgumentCaptor<com.yichen.mall.trade.entity.OrderInvoiceRed> captor =
                ArgumentCaptor.forClass(com.yichen.mall.trade.entity.OrderInvoiceRed.class);

        OrderInvoiceViews.RedResult result = service.red(31L, red("20.00", null, "订单部分退款 20 元"), "admin");

        verify(redMapper).insert(captor.capture());
        com.yichen.mall.trade.entity.OrderInvoiceRed saved = captor.getValue();
        assertEquals(new BigDecimal("20.00"), saved.getAmount());
        assertEquals(31L, saved.getInvoiceId());
        assertEquals(ORDER_ID, saved.getOrderId());
        assertEquals(ORDER_NO, saved.getOrderNo());
        assertEquals("25312000000123456789", saved.getInvoiceNo());
        assertEquals("admin", saved.getCreatedBy());
        assertEquals(LocalDate.now(), saved.getRedDate());
        assertTrue(saved.getRedNo().startsWith("RC"));
        assertEquals(16, saved.getRedNo().length());
        assertEquals(41L, result.redId());
        assertEquals(0, new BigDecimal("30.00").compareTo(result.redRemain()));
        assertEquals(OrderInvoiceViews.RED_PENDING, result.redStatus());
        // 票面与票状态都不改：红冲是登记，不是改写历史
        verify(invoiceMapper, never()).update(any(), any());
    }

    @Test
    void redSecondCallUsesAccumulatedTotal() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(3, "100.00", "30.00", "0.00"));
        when(queryMapper.selectRedTotals(any())).thenReturn(List.of(new OrderInvoiceRedRow(31L,
                new BigDecimal("20.00"), 1)));

        OrderInvoiceViews.RedResult result = service.red(31L, red("10.00", null, "剩余退款"), "admin");

        assertEquals(0, new BigDecimal("30.00").compareTo(result.redAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(result.redRemain()));
        assertEquals(OrderInvoiceViews.RED_DONE, result.redStatus());
    }

    @Test
    void redCapsAtInvoiceAmountEvenIfRefundIsBigger() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(3, "100.00", "100.00", "20.00"));
        OrderInvoiceViews.RedResult result = service.red(31L, red("100.00", null, "整单退款"), "admin");
        assertEquals(0, new BigDecimal("100.00").compareTo(result.redAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(result.redRemain()));
    }

    @Test
    void redsReturnsRecordsForInvoice() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_ISSUED));
        when(redMapper.selectList(any())).thenReturn(List.of(redEntity("25.00")));
        List<OrderInvoiceViews.RedView> list = service.reds(31L);
        assertEquals(1, list.size());
        assertEquals(0, new BigDecimal("25.00").compareTo(list.get(0).amount()));
        assertEquals("订单部分退款", list.get(0).reason());
    }

    @Test
    void detailCarriesRefundedTotalAndReds() {
        when(invoiceMapper.selectById(31L)).thenReturn(invoice(OrderInvoice.STATUS_ISSUED));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(3, "100.00", "40.00", "10.00"));
        when(queryMapper.selectRedTotals(any())).thenReturn(List.of(new OrderInvoiceRedRow(31L,
                new BigDecimal("25.00"), 1)));
        when(redMapper.selectList(any())).thenReturn(List.of(redEntity("25.00")));

        OrderInvoiceViews.Detail detail = service.detail(31L);

        assertEquals(0, new BigDecimal("50.00").compareTo(detail.refundedTotal()));
        assertEquals(0, new BigDecimal("25.00").compareTo(detail.invoice().redAmount()));
        assertEquals(0, new BigDecimal("25.00").compareTo(detail.invoice().redRemain()));
        assertEquals(OrderInvoiceViews.RED_PENDING, detail.invoice().redStatus());
        assertEquals(1, detail.reds().size());
    }

    // ---------- 辅助 ----------

    private void assertIssueMessage(String expected, OrderInvoiceRequests.Issue request) {
        BizException e = assertThrows(BizException.class, () -> service.issue(31L, request, "admin"));
        assertEquals(expected, e.getMessage());
    }

    private void assertMessage(String expected, int titleType, String title, String taxNo, String email,
                               int invoiceType) {
        assertMessage(expected, titleType, title, taxNo, email, invoiceType, null);
    }

    private void assertMessage(String expected, int titleType, String title, String taxNo, String email,
                               int invoiceType, String remark) {
        BizException e = assertThrows(BizException.class, () -> service.apply(USER_ID, ORDER_ID,
                apply(titleType, title, taxNo, email, invoiceType, remark)));
        assertEquals(expected, e.getMessage());
    }

    private static OrderInvoiceRequests.Red red(String amount, String redDate, String reason) {
        return new OrderInvoiceRequests.Red(new BigDecimal(amount), "24412000000987654321", redDate,
                reason == null ? "订单退款红冲" : reason);
    }

    private static com.yichen.mall.trade.entity.OrderInvoiceRed redEntity(String amount) {
        com.yichen.mall.trade.entity.OrderInvoiceRed entity =
                new com.yichen.mall.trade.entity.OrderInvoiceRed();
        entity.setId(41L);
        entity.setRedNo("RC20261230000001");
        entity.setInvoiceId(31L);
        entity.setOrderId(ORDER_ID);
        entity.setOrderNo(ORDER_NO);
        entity.setInvoiceNo("25312000000123456789");
        entity.setAmount(new BigDecimal(amount));
        entity.setRedInvoiceNo("24412000000987654321");
        entity.setRedDate(LocalDate.now());
        entity.setReason("订单部分退款");
        entity.setCreatedBy("admin");
        entity.setCreatedAt(LocalDateTime.now());
        return entity;
    }

    private static OrderInvoiceRequests.Apply apply(int titleType, String title, String taxNo, String email,
                                                    int invoiceType, String remark) {
        return new OrderInvoiceRequests.Apply(titleType, title, taxNo, email, invoiceType, remark);
    }

    private static Order order(int status, String payAmount, String refundedAmount, String refundedFreight) {
        Order order = new Order();
        order.setId(ORDER_ID);
        order.setOrderNo(ORDER_NO);
        order.setUserId(USER_ID);
        order.setStatus(status);
        order.setPayTime(LocalDateTime.now().minusDays(2));
        order.setPayAmount(new BigDecimal(payAmount));
        order.setRefundedAmount(new BigDecimal(refundedAmount));
        order.setRefundedFreight(new BigDecimal(refundedFreight));
        return order;
    }

    private static OrderInvoice invoice(int status) {
        OrderInvoice invoice = new OrderInvoice();
        invoice.setId(31L);
        invoice.setOrderId(ORDER_ID);
        invoice.setOrderNo(ORDER_NO);
        invoice.setUserId(USER_ID);
        invoice.setTitleType(OrderInvoice.TITLE_COMPANY);
        invoice.setTitle("杭州易宸科技有限公司");
        invoice.setTaxNo("91330100MA2AB3CD4E");
        invoice.setEmail("fin@yichen.dev");
        invoice.setInvoiceType(OrderInvoice.TYPE_NORMAL);
        invoice.setAmount(new BigDecimal("100.00"));
        invoice.setStatus(status);
        invoice.setInvoiceNo(status == OrderInvoice.STATUS_ISSUED ? "25312000000123456789" : null);
        invoice.setIssuedAt(status == OrderInvoice.STATUS_ISSUED ? LocalDate.now() : null);
        invoice.setRejectReason(status == OrderInvoice.STATUS_REJECTED ? "抬头与税号不一致" : null);
        invoice.setCreatedAt(LocalDateTime.now());
        return invoice;
    }
}
