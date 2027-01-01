package com.yichen.mall.refundanalysis.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.refundanalysis.dto.RefundAnalysisViews;
import com.yichen.mall.refundanalysis.mapper.RefundAnalysisQueryMapper;
import com.yichen.mall.refundanalysis.mapper.RefundAnalysisRows;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 售后退款归因（M87）：日期与参数归一、状态口径、两套金额与差额、占比、原因排序（未分类最后）、
 * SKU 排行（topReason 择优 / truncated / amountTotal）、CSV 列与护栏。
 *
 * <p>金额断言带 2 位 scale（{@code HALF_UP}），比率为 1 位；空窗口断言 {@code 0} 与
 * {@code 0.00} 而不是 {@code null}——「空区间」在本视图是「真的 0」，「算不出的比率」才是 {@code null}。
 */
class RefundAnalysisServiceTest {

    private RefundAnalysisQueryMapper queryMapper;

    private RefundAnalysisService service;

    @BeforeEach
    void setUp() {
        queryMapper = mock(RefundAnalysisQueryMapper.class);
        service = new RefundAnalysisService(queryMapper, new CsvCodec());
    }

    // ---------- 口径常量 ----------

    @Test
    void analyzedStatusesOnlyCoverSevenOngoingOrRefundedStates() {
        assertEquals(List.of(0, 1, 4, 5, 6, 7, 8), RefundAnalysisService.STATUSES);
        assertFalse(RefundAnalysisService.STATUSES.contains(2));
        assertFalse(RefundAnalysisService.STATUSES.contains(3));
        assertFalse(RefundAnalysisService.STATUSES.contains(9));
    }

    // ---------- 日期 ----------

    @Test
    void parseDateAcceptsIsoAndRejectsOthers() {
        assertEquals(LocalDate.of(2026, 12, 3), RefundAnalysisService.parseDate("2026-12-03"));
        assertEquals(LocalDate.of(2026, 12, 3), RefundAnalysisService.parseDate(" 2026-12-03 "));
        assertEquals("日期格式不正确", assertThrows(BizException.class,
                () -> RefundAnalysisService.parseDate("2026-13-01")).getMessage());
        assertEquals("日期格式不正确", assertThrows(BizException.class,
                () -> RefundAnalysisService.parseDate("2026/12/03")).getMessage());
        assertEquals("日期格式不正确", assertThrows(BizException.class,
                () -> RefundAnalysisService.parseDate(null)).getMessage());
        assertEquals("日期格式不正确", assertThrows(BizException.class,
                () -> RefundAnalysisService.parseDate("  ")).getMessage());
    }

    @Test
    void windowIsHalfOpenAndSpanCappedAt366Days() {
        when(queryMapper.summaryOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(new RefundAnalysisRows.SummaryRow(0L, 0L, 0L, null, 0L));
        when(queryMapper.itemAggOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(new RefundAnalysisRows.ItemAggRow(0L, null));
        when(queryMapper.reasonsOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(List.of());
        when(queryMapper.reasonSkuCountsOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(List.of());

        RefundAnalysisViews.Summary summary = service.summary("2026-01-01", "2027-01-01", null, null);
        verify(queryMapper).summaryOf(
                LocalDateTime.of(2026, 1, 1, 0, 0),
                LocalDateTime.of(2027, 1, 2, 0, 0),
                RefundAnalysisService.STATUSES, null, null, false);
        assertEquals("2026-01-01", summary.from());
        assertEquals("2027-01-01", summary.to());

        assertEquals("统计区间不能超过 366 天", assertThrows(BizException.class,
                () -> service.summary("2026-01-01", "2027-01-02", null, null)).getMessage());
        assertEquals("开始日期不能晚于结束日期", assertThrows(BizException.class,
                () -> service.summary("2027-01-01", "2026-12-31", null, null)).getMessage());
    }

    @Test
    void typeOnlyAcceptsOneTwoThree() {
        assertEquals("售后类型只能是 1（仅退款）/ 2（退货退款）/ 3（换货）",
                assertThrows(BizException.class,
                        () -> service.export("2026-12-01", "2026-12-02", "4", null)).getMessage());
        assertEquals("售后类型只能是 1（仅退款）/ 2（退货退款）/ 3（换货）",
                assertThrows(BizException.class,
                        () -> service.export("2026-12-01", "2026-12-02", "abc", null)).getMessage());
    }

    @Test
    void reasonCodeUnclassifiedKeywordIsParsedAsFilter() {
        when(queryMapper.exportRowsCount(any(), any(), anyList(), any(), any(), anyBoolean())).thenReturn(0L);
        when(queryMapper.exportRowsOf(any(), any(), anyList(), any(), any(), anyBoolean())).thenReturn(List.of());

        service.export("2026-12-01", "2026-12-02", null, "unclassified");
        verify(queryMapper).exportRowsOf(any(), any(), anyList(), isNull(), isNull(), eq(true));

        service.export("2026-12-01", "2026-12-02", null, " quality_issue ");
        verify(queryMapper).exportRowsOf(any(), any(), anyList(), isNull(), eq("QUALITY_ISSUE"), eq(false));

        assertEquals("原因编码不能超过 32 个字符", assertThrows(BizException.class,
                () -> service.export("2026-12-01", "2026-12-02", null, "A".repeat(33))).getMessage());
    }

    @Test
    void limitFallsBackOnGarbageAndRejectsOutOfRange() {
        when(queryMapper.skuRowsOf(any(), any(), anyList(), any(), any(), anyBoolean(), any(), anyInt()))
                .thenReturn(List.of());
        when(queryMapper.skuTotalOf(any(), any(), anyList(), any(), any(), anyBoolean(), any())).thenReturn(0L);
        when(queryMapper.itemAggOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(new RefundAnalysisRows.ItemAggRow(0L, null));

        service.skus("2026-12-01", "2026-12-02", null, null, null, null);
        verify(queryMapper).skuRowsOf(any(), any(), anyList(), any(), any(), anyBoolean(), isNull(), eq(50));

        // 非数字回落 50：连同上一行（null）共两次都按 50 下发
        service.skus("2026-12-01", "2026-12-02", null, null, null, "abc");
        verify(queryMapper, times(2))
                .skuRowsOf(any(), any(), anyList(), any(), any(), anyBoolean(), isNull(), eq(50));

        assertEquals("排行条数只能是 1~200 条", assertThrows(BizException.class,
                () -> service.skus("2026-12-01", "2026-12-02", null, null, null, "0")).getMessage());
        assertEquals("排行条数只能是 1~200 条", assertThrows(BizException.class,
                () -> service.skus("2026-12-01", "2026-12-02", null, null, null, "201")).getMessage());
        assertEquals("关键字不能超过 32 个字符", assertThrows(BizException.class,
                () -> service.skus("2026-12-01", "2026-12-02", null, null, "k".repeat(33), null)).getMessage());
    }

    // ---------- 概览 ----------

    @Test
    void summaryMergesHeadAndItemAggregatesWithTwoAmountDefinitions() {
        stubSummary();
        RefundAnalysisViews.Summary summary = service.summary("2026-12-03", "2027-01-01", null, null);

        assertEquals(12, summary.refundCount());
        assertEquals(15, summary.refundQty());
        assertEquals(new BigDecimal("820.00"), summary.refundAmount());
        assertEquals(new BigDecimal("851.00"), summary.skuAmount());
        assertEquals(new BigDecimal("31.00"), summary.amountGap());
        assertEquals(7, summary.skuCount());
        assertEquals(3, summary.exchangeQty());
        assertEquals(2, summary.unclassifiedCount());
    }

    @Test
    void reasonsAreSortedByQtyDescWithUnclassifiedLast() {
        stubSummary();
        List<RefundAnalysisViews.Reason> reasons = service.summary("2026-12-03", "2027-01-01", null, null)
                .reasons();

        assertEquals(List.of("QUALITY_ISSUE", "SIZE_NOT_FIT", ""),
                reasons.stream().map(RefundAnalysisViews.Reason::code).toList());
        assertEquals(List.of("质量问题（破损 / 瑕疵）", "尺寸 / 规格不合适", "未分类"),
                reasons.stream().map(RefundAnalysisViews.Reason::name).toList());
        assertEquals(List.of(3L, 2L, 1L),
                reasons.stream().map(RefundAnalysisViews.Reason::skuCount).toList());
        // 占比按件数：6/15=40.0、4/15=26.7、2/15=13.3
        assertEquals(List.of(new BigDecimal("40.0"), new BigDecimal("26.7"), new BigDecimal("13.3")),
                reasons.stream().map(RefundAnalysisViews.Reason::ratio).toList());
    }

    @Test
    void emptyWindowReportsZerosAndNoReasons() {
        when(queryMapper.summaryOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(new RefundAnalysisRows.SummaryRow(0L, 0L, 0L, null, 0L));
        when(queryMapper.itemAggOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(new RefundAnalysisRows.ItemAggRow(null, null));
        when(queryMapper.reasonsOf(any(), any(), anyList(), any(), any(), anyBoolean())).thenReturn(List.of());
        when(queryMapper.reasonSkuCountsOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(List.of());

        RefundAnalysisViews.Summary summary = service.summary("2020-01-01", "2020-01-31", null, null);

        assertEquals(0, summary.refundCount());
        assertEquals(0, summary.refundQty());
        assertEquals(new BigDecimal("0.00"), summary.refundAmount());
        assertEquals(new BigDecimal("0.00"), summary.skuAmount());
        assertEquals(new BigDecimal("0.00"), summary.amountGap());
        assertEquals(0, summary.skuCount());
        assertTrue(summary.reasons().isEmpty());
    }

    @Test
    void nullHeadRowIsTreatedAsEmptyRatherThanThrowing() {
        when(queryMapper.summaryOf(any(), any(), anyList(), any(), any(), anyBoolean())).thenReturn(null);
        when(queryMapper.itemAggOf(any(), any(), anyList(), any(), any(), anyBoolean())).thenReturn(null);
        when(queryMapper.reasonsOf(any(), any(), anyList(), any(), any(), anyBoolean())).thenReturn(List.of());
        when(queryMapper.reasonSkuCountsOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(List.of());

        RefundAnalysisViews.Summary summary = service.summary("2026-12-03", "2027-01-01", null, null);

        assertEquals(0, summary.refundCount());
        assertEquals(0, summary.exchangeQty());
        assertEquals(0, summary.unclassifiedCount());
    }

    // ---------- SKU 排行 ----------

    @Test
    void skuRankingCarriesTotalsTopReasonAndTruncation() {
        stubSummary();
        when(queryMapper.skuRowsOf(any(), any(), anyList(), any(), any(), anyBoolean(), any(), anyInt()))
                .thenReturn(List.of(
                        new RefundAnalysisRows.SkuRow(12L, "SP000009-0001", "浅灰", "纯棉短袖 T 恤",
                                3L, "杭州锦程纺织", 4L, new BigDecimal("156.00"), 3L,
                                LocalDateTime.of(2026, 12, 28, 10, 11, 12)),
                        new RefundAnalysisRows.SkuRow(13L, null, null, null,
                                null, null, 1L, null, 1L, null)));
        when(queryMapper.skuTotalOf(any(), any(), anyList(), any(), any(), anyBoolean(), any())).thenReturn(9L);
        when(queryMapper.skuReasonsOf(any(), any(), anyList(), any(), any(), anyBoolean(), anyList()))
                .thenReturn(List.of(
                        new RefundAnalysisRows.SkuReasonRow(12L, "SIZE_NOT_FIT", "尺寸 / 规格不合适", 80, 3L),
                        new RefundAnalysisRows.SkuReasonRow(12L, "QUALITY_ISSUE", "质量问题（破损 / 瑕疵）", 50, 3L),
                        new RefundAnalysisRows.SkuReasonRow(13L, null, null, null, 1L)));

        RefundAnalysisViews.SkuRanking ranking = service.skus("2026-12-03", "2027-01-01", null, null, "  ", null);

        assertEquals(9, ranking.total());
        assertTrue(ranking.truncated());
        assertEquals(new BigDecimal("851.00"), ranking.amountTotal());
        assertEquals(2, ranking.rows().size());

        RefundAnalysisViews.Sku first = ranking.rows().get(0);
        assertEquals(12L, first.skuId());
        assertEquals("SP000009-0001", first.skuNo());
        assertEquals(3L, first.supplierId());
        assertEquals("杭州锦程纺织", first.supplierName());
        assertEquals(4, first.qty());
        assertEquals(new BigDecimal("156.00"), first.amount());
        assertEquals("2026-12-28 10:11", first.lastApplyTime());
        // 并列件数时取字典 sort_no 小的：QUALITY_ISSUE(50) 胜 SIZE_NOT_FIT(80)
        assertEquals("QUALITY_ISSUE", first.topReason());
        assertEquals("质量问题（破损 / 瑕疵）", first.topReasonName());

        RefundAnalysisViews.Sku second = ranking.rows().get(1);
        assertEquals("", second.skuNo());
        assertEquals(0L, second.supplierId());
        assertEquals("", second.supplierName());
        assertEquals("", second.topReason());
        assertEquals("未分类", second.topReasonName());
        assertEquals("", second.lastApplyTime());
        assertEquals(new BigDecimal("0.00"), second.amount());
    }

    @Test
    void skuRankingWithoutRowsSkipsSecondQueryAndIsNotTruncated() {
        when(queryMapper.skuRowsOf(any(), any(), anyList(), any(), any(), anyBoolean(), any(), anyInt()))
                .thenReturn(List.of());
        when(queryMapper.skuTotalOf(any(), any(), anyList(), any(), any(), anyBoolean(), any())).thenReturn(0L);
        when(queryMapper.itemAggOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(new RefundAnalysisRows.ItemAggRow(0L, new BigDecimal("0.00")));

        RefundAnalysisViews.SkuRanking ranking = service.skus("2026-12-03", "2027-01-01", null, null, null, "10");

        assertTrue(ranking.rows().isEmpty());
        assertFalse(ranking.truncated());
        verify(queryMapper, org.mockito.Mockito.never())
                .skuReasonsOf(any(), any(), anyList(), any(), any(), anyBoolean(), anyList());
    }

    // ---------- 导出 ----------

    @Test
    void exportWritesNineColumnsWithBomAndUnclassifiedLabels() {
        when(queryMapper.exportRowsCount(any(), any(), anyList(), any(), any(), anyBoolean())).thenReturn(2L);
        when(queryMapper.exportRowsOf(any(), any(), anyList(), any(), any(), anyBoolean())).thenReturn(List.of(
                new RefundAnalysisRows.ExportRow("QUALITY_ISSUE", "质量问题（破损 / 瑕疵）", 12L, "SP000009-0001",
                        "浅灰", "纯棉短袖 T 恤", 3L, "杭州锦程纺织", 4L, new BigDecimal("156.00"), 3L),
                new RefundAnalysisRows.ExportRow(null, null, 13L, null, null, null,
                        null, null, 1L, null, 1L)));

        String csv = new String(service.export("2026-12-03", "2027-01-01", null, null),
                StandardCharsets.UTF_8);

        assertTrue(csv.startsWith(CsvCodec.BOM));
        List<String> lines = csv.substring(1).lines().toList();
        assertEquals(3, lines.size());
        assertEquals("reasonCode,reasonName,skuNo,skuName,spuName,supplierName,qty,amount,count", lines.get(0));
        assertEquals("QUALITY_ISSUE,质量问题（破损 / 瑕疵）,SP000009-0001,浅灰,纯棉短袖 T 恤,杭州锦程纺织,4,156.00,3",
                lines.get(1));
        // 未分类：code 空、name「未分类」、其余空串、金额 null 但输出 0.00（金额口径不写空串，
        // 因为 SKU 行一定有一行明细金额，null 只可能来自历史脏数据）
        assertEquals(",未分类,,,,,1,0.00,1", lines.get(2));
    }

    @Test
    void exportRejectsMoreThanTwentyThousandRows() {
        when(queryMapper.exportRowsCount(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(20001L);

        assertEquals("明细超过 20000 行，请缩小统计区间后再导出",
                assertThrows(BizException.class,
                        () -> service.export("2026-12-03", "2027-01-01", null, null)).getMessage());
    }

    @Test
    void ratioIsNullWhenDenominatorIsZero() {
        when(queryMapper.summaryOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(new RefundAnalysisRows.SummaryRow(1L, 0L, 0L, new BigDecimal("0.00"), 0L));
        when(queryMapper.itemAggOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(new RefundAnalysisRows.ItemAggRow(1L, new BigDecimal("0.00")));
        when(queryMapper.reasonsOf(any(), any(), anyList(), any(), any(), anyBoolean())).thenReturn(List.of(
                new RefundAnalysisRows.ReasonRow("OTHER", "其他原因", 999, 1L, 0L, new BigDecimal("0.00"))));
        when(queryMapper.reasonSkuCountsOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(List.of(new RefundAnalysisRows.ReasonSkuRow("OTHER", 1L)));

        List<RefundAnalysisViews.Reason> reasons = service.summary("2026-12-03", "2027-01-01", null, null)
                .reasons();

        assertEquals(1, reasons.size());
        assertNull(reasons.get(0).ratio());
    }

    /**
     * SQL 层已把「字典查不到的码」归一成 NULL（见 mapper 注释），所以「code 有值但 name 为空」
     * 在真实数据里不会出现；这里守住 service 的防御性兜底（万一归一被改坏，页面显示编码而不是空白）。
     */
    @Test
    void reasonWithMissingDictionaryNameFallsBackToCode() {
        when(queryMapper.summaryOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(new RefundAnalysisRows.SummaryRow(1L, 2L, 0L, new BigDecimal("10.00"), 0L));
        when(queryMapper.itemAggOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(new RefundAnalysisRows.ItemAggRow(1L, new BigDecimal("10.00")));
        when(queryMapper.reasonsOf(any(), any(), anyList(), any(), any(), anyBoolean())).thenReturn(List.of(
                new RefundAnalysisRows.ReasonRow("E2E_RENAMED", null, null, 1L, 2L, new BigDecimal("10.00"))));
        when(queryMapper.reasonSkuCountsOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(List.of(new RefundAnalysisRows.ReasonSkuRow("E2E_RENAMED", 1L)));

        RefundAnalysisViews.Reason reason = service.summary("2026-12-03", "2027-01-01", null, null)
                .reasons().get(0);

        assertEquals("E2E_RENAMED", reason.code());
        assertEquals("E2E_RENAMED", reason.name());
        assertEquals(new BigDecimal("100.0"), reason.ratio());
    }

    @Test
    void summaryPassesTypeAndReasonThrough() {
        stubSummary();
        service.summary("2026-12-03", "2027-01-01", " 3 ", "SIZE_NOT_FIT");
        verify(queryMapper).summaryOf(
                LocalDateTime.of(2026, 12, 3, 0, 0),
                LocalDateTime.of(2027, 1, 2, 0, 0),
                RefundAnalysisService.STATUSES, 3, "SIZE_NOT_FIT", false);
    }

    // ---------- 夹具 ----------

    private void stubSummary() {
        when(queryMapper.summaryOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(new RefundAnalysisRows.SummaryRow(12L, 15L, 3L, new BigDecimal("820.00"), 2L));
        when(queryMapper.itemAggOf(any(), any(), anyList(), any(), any(), anyBoolean()))
                .thenReturn(new RefundAnalysisRows.ItemAggRow(7L, new BigDecimal("851.00")));
        when(queryMapper.reasonsOf(any(), any(), anyList(), any(), any(), anyBoolean())).thenReturn(List.of(
                new RefundAnalysisRows.ReasonRow("SIZE_NOT_FIT", "尺寸 / 规格不合适", 80, 3L, 4L,
                        new BigDecimal("200.00")),
                new RefundAnalysisRows.ReasonRow(null, null, null, 2L, 2L, new BigDecimal("100.00")),
                new RefundAnalysisRows.ReasonRow("QUALITY_ISSUE", "质量问题（破损 / 瑕疵）", 50, 5L, 6L,
                        new BigDecimal("320.00"))));
        when(queryMapper.reasonSkuCountsOf(any(), any(), anyList(), any(), any(), anyBoolean())).thenReturn(List.of(
                new RefundAnalysisRows.ReasonSkuRow("SIZE_NOT_FIT", 2L),
                new RefundAnalysisRows.ReasonSkuRow(null, 1L),
                new RefundAnalysisRows.ReasonSkuRow("QUALITY_ISSUE", 3L)));
    }

}
