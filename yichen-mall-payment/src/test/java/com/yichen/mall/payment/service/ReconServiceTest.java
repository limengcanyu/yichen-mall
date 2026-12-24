package com.yichen.mall.payment.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.channel.MockReconChannel;
import com.yichen.mall.payment.dto.ReconBatchView;
import com.yichen.mall.payment.dto.ReconDiffView;
import com.yichen.mall.payment.dto.ReconRunRequest;
import com.yichen.mall.payment.entity.PayRecord;
import com.yichen.mall.payment.entity.ReconBatch;
import com.yichen.mall.payment.entity.ReconDiff;
import com.yichen.mall.payment.mapper.PayRecordMapper;
import com.yichen.mall.payment.mapper.ReconBatchMapper;
import com.yichen.mall.payment.mapper.ReconDiffMapper;
import com.yichen.mall.product.service.CsvCodec;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 支付对账服务单测（M54）：三类差异判定、汇总不变量、重复对账拒绝、处理推进批次、CSV 校验与导出。
 */
class ReconServiceTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 23);

    private ReconBatchMapper batchMapper;
    private ReconDiffMapper diffMapper;
    private PayRecordMapper payRecordMapper;
    private ReconService service;

    private final AtomicReference<ReconBatch> insertedBatch = new AtomicReference<>();

    @BeforeAll
    static void initTableMeta() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                ReconBatch.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                ReconDiff.class);
    }

    @BeforeEach
    void setUp() {
        batchMapper = mock(ReconBatchMapper.class);
        diffMapper = mock(ReconDiffMapper.class);
        payRecordMapper = mock(PayRecordMapper.class);
        service = new ReconService(batchMapper, diffMapper, payRecordMapper,
                List.of(new MockReconChannel()), new CsvCodec());
        stubBase();
    }

    /** 公共桩：无重复批次、单号不撞、插入回填 id、详情可回查。 */
    private void stubBase() {
        when(batchMapper.selectOne(any())).thenReturn(null);
        when(batchMapper.selectCount(any())).thenReturn(0L);
        when(batchMapper.insert(any(ReconBatch.class))).thenAnswer(inv -> {
            ReconBatch batch = inv.getArgument(0);
            batch.setId(1L);
            insertedBatch.set(batch);
            return 1;
        });
        when(batchMapper.selectById(any())).thenAnswer(inv -> insertedBatch.get());
        when(diffMapper.insert(any(ReconDiff.class))).thenReturn(1);
        when(diffMapper.countByType(any())).thenReturn(List.of());
    }

    private static PayRecord pay(String payNo, String amount) {
        PayRecord record = new PayRecord();
        record.setPayNo(payNo);
        record.setOrderNo("Y" + payNo);
        record.setChannel("mock");
        record.setAmount(new BigDecimal(amount));
        record.setStatus(1);
        record.setPayTime(DAY.atTime(10, 0));
        return record;
    }

    private static ReconRunRequest request(String inject) {
        ReconRunRequest request = new ReconRunRequest();
        request.setChannel("mock");
        request.setReconDate(DAY);
        request.setInject(inject);
        return request;
    }

    private List<ReconDiff> capturedDiffs() {
        ArgumentCaptor<ReconDiff> captor = ArgumentCaptor.forClass(ReconDiff.class);
        verify(diffMapper, org.mockito.Mockito.atLeast(0)).insert(captor.capture());
        return captor.getAllValues();
    }

    // ---------- 对账 ----------

    @Test
    void balancedReconHasNoDiffAndStatusBalanced() {
        when(payRecordMapper.selectSuccessForRecon(any(), any(), any()))
                .thenReturn(List.of(pay("PAY1", "329.00"), pay("PAY2", "99.50")));

        service.run(request(null), "admin");

        ReconBatch batch = insertedBatch.get();
        assertEquals(ReconService.STATUS_BALANCED, batch.getStatus());
        assertEquals(2, batch.getLocalCount());
        assertEquals(2, batch.getChannelCount());
        assertEquals(2, batch.getMatchedCount());
        assertEquals(0, batch.getDiffCount());
        assertEquals(0, new BigDecimal("428.50").compareTo(batch.getLocalAmount()));
        assertEquals(0, new BigDecimal("428.50").compareTo(batch.getChannelAmount()));
        verify(diffMapper, never()).insert(any(ReconDiff.class));
    }

    @Test
    void allThreeKindsOfDiffAreDetectedWithSignedAmounts() {
        when(payRecordMapper.selectSuccessForRecon(any(), any(), any()))
                .thenReturn(List.of(pay("PAY1", "329.00"), pay("PAY2", "99.50")));

        service.run(request("channelOnly,localOnly,amountMismatch"), "admin");

        List<ReconDiff> diffs = capturedDiffs();
        assertEquals(3, diffs.size());
        ReconBatch batch = insertedBatch.get();
        assertEquals(ReconService.STATUS_PENDING, batch.getStatus());
        assertEquals(3, batch.getDiffCount());
        assertEquals(0, batch.getMatchedCount());
        // 不变量：一致 + 差异 = 并集（本例并集 = PAY1、PAY2、MOCKX 三笔）
        assertEquals(3, batch.getMatchedCount() + batch.getDiffCount());
        // 差额绝对值之和 = 0.01 + 99.50 + 0.01
        assertEquals(0, new BigDecimal("99.52").compareTo(batch.getDiffAmount()));

        List<ReconDiff> channelOnly = diffs.stream()
                .filter(d -> d.getDiffType() == ReconService.DIFF_CHANNEL_ONLY).toList();
        assertEquals(1, channelOnly.size());
        assertNull(channelOnly.get(0).getPayNo());
        assertEquals(0, new BigDecimal("0.01").compareTo(channelOnly.get(0).getDiffAmount()));

        List<ReconDiff> localOnly = diffs.stream()
                .filter(d -> d.getDiffType() == ReconService.DIFF_LOCAL_ONLY).toList();
        assertEquals(1, localOnly.size());
        assertEquals("PAY2", localOnly.get(0).getPayNo());
        assertEquals(0, new BigDecimal("-99.50").compareTo(localOnly.get(0).getDiffAmount()));

        List<ReconDiff> mismatch = diffs.stream()
                .filter(d -> d.getDiffType() == ReconService.DIFF_AMOUNT_MISMATCH).toList();
        assertEquals(1, mismatch.size());
        assertEquals("PAY1", mismatch.get(0).getPayNo());
        assertEquals("YPAY1", mismatch.get(0).getOrderNo());
        assertEquals(0, new BigDecimal("0.01").compareTo(mismatch.get(0).getDiffAmount()));
    }

    @Test
    void reconRejectsFutureDate() {
        ReconRunRequest request = request(null);
        request.setReconDate(LocalDate.now().plusDays(1));

        BizException e = assertThrows(BizException.class, () -> service.run(request, "admin"));

        assertTrue(e.getMessage().contains("不能晚于今天"));
    }

    @Test
    void reconRejectsChannelWithoutBillDownload() {
        ReconRunRequest request = request(null);
        request.setChannel("wechat");

        BizException e = assertThrows(BizException.class, () -> service.run(request, "admin"));

        assertTrue(e.getMessage().contains("对账单下载未配置"));
    }

    @Test
    void reconRejectsDuplicateBatchForSameChannelAndDay() {
        ReconBatch existing = new ReconBatch();
        existing.setId(9L);
        existing.setReconNo("RC20261223000009");
        when(batchMapper.selectOne(any())).thenReturn(existing);

        BizException e = assertThrows(BizException.class, () -> service.run(request(null), "admin"));

        assertTrue(e.getMessage().contains("RC20261223000009"));
        verify(batchMapper, never()).insert(any(ReconBatch.class));
    }

    // ---------- 差异处理 ----------

    @Test
    void handleDiffAdvancesBatchToHandledWhenNoPendingLeft() {
        ReconDiff diff = new ReconDiff();
        diff.setId(5L);
        diff.setBatchId(1L);
        diff.setDiffType(ReconService.DIFF_AMOUNT_MISMATCH);
        diff.setStatus(ReconService.DIFF_PENDING);
        when(diffMapper.selectById(5L)).thenReturn(diff);
        when(diffMapper.update(any(), any())).thenAnswer(inv -> {
            diff.setStatus(ReconService.DIFF_HANDLED);
            diff.setHandledBy("admin");
            return 1;
        });
        when(diffMapper.selectCount(any())).thenReturn(0L);
        when(batchMapper.update(any(), any())).thenReturn(1);

        ReconDiffView view = service.handle(5L, ReconService.DIFF_HANDLED, "已联系渠道", "admin");

        assertEquals(ReconService.DIFF_HANDLED, view.status());
        assertEquals("已处理", view.statusLabel());
        assertEquals("admin", view.handledBy());
        verify(batchMapper, times(1)).update(any(), any());
    }

    @Test
    void handleDiffRejectsAlreadyHandled() {
        ReconDiff diff = new ReconDiff();
        diff.setId(5L);
        diff.setBatchId(1L);
        diff.setStatus(ReconService.DIFF_HANDLED);
        when(diffMapper.selectById(5L)).thenReturn(diff);
        when(diffMapper.update(any(), any())).thenReturn(0);

        BizException e = assertThrows(BizException.class,
                () -> service.handle(5L, ReconService.DIFF_IGNORED, null, "admin"));

        assertTrue(e.getMessage().contains("已处理"));
    }

    @Test
    void voidBatchMarksStatusVoid() {
        ReconBatch batch = new ReconBatch();
        batch.setId(1L);
        batch.setReconNo("RC20261223000001");
        batch.setStatus(ReconService.STATUS_PENDING);
        insertedBatch.set(batch);
        when(batchMapper.update(any(), any())).thenAnswer(inv -> {
            batch.setStatus(ReconService.STATUS_VOID);
            batch.setVoidedBy("admin");
            return 1;
        });

        ReconBatchView view = service.voidOne(1L, "拉错账期", "admin");

        assertEquals(ReconService.STATUS_VOID, view.status());
        assertEquals("已作废", view.statusLabel());
        assertEquals("admin", view.voidedBy());
    }

    @Test
    void voidRejectsAlreadyVoidedBatch() {
        ReconBatch batch = new ReconBatch();
        batch.setId(1L);
        batch.setStatus(ReconService.STATUS_VOID);
        insertedBatch.set(batch);

        BizException e = assertThrows(BizException.class, () -> service.voidOne(1L, null, "admin"));

        assertTrue(e.getMessage().contains("已作废"));
    }

    // ---------- CSV 导入 ----------

    private static byte[] csv(String body) {
        return body.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void importCsvParsesBillAndCompares() {
        when(payRecordMapper.selectSuccessForRecon(any(), any(), any()))
                .thenReturn(List.of(pay("PAY1", "100.00"), pay("PAY2", "50.00")));
        String body = "outTradeNo,channelTradeNo,amount,paidAt\n"
                + "PAY1,TXN1,100.00,2026-12-23 10:00:00\n"
                + "PAY3,TXN3,20.00,2026-12-23\n";

        service.importCsv("mock", DAY, null, csv(body), "admin");

        ReconBatch batch = insertedBatch.get();
        assertEquals(ReconService.SOURCE_IMPORT, batch.getSource());
        assertEquals(2, batch.getChannelCount());
        assertEquals(2, batch.getDiffCount());
        assertEquals(1, batch.getMatchedCount());
        List<ReconDiff> diffs = capturedDiffs();
        assertEquals(1, diffs.stream().filter(d -> d.getDiffType() == ReconService.DIFF_LOCAL_ONLY).count());
        assertEquals(1, diffs.stream().filter(d -> d.getDiffType() == ReconService.DIFF_CHANNEL_ONLY).count());
    }

    @Test
    void importRejectsMissingHeaderColumn() {
        BizException e = assertThrows(BizException.class, () -> service.importCsv(
                "mock", DAY, null, csv("outTradeNo,amount\nPAY1,10.00\n"), "admin"));

        assertTrue(e.getMessage().contains("表头必须包含"));
    }

    @Test
    void importRejectsDuplicateOutTradeNo() {
        String body = "outTradeNo,channelTradeNo,amount,paidAt\n"
                + "PAY1,TXN1,10.00,\n"
                + "PAY1,TXN2,10.00,\n";

        BizException e = assertThrows(BizException.class,
                () -> service.importCsv("mock", DAY, null, csv(body), "admin"));

        assertTrue(e.getMessage().contains("重复"));
    }

    @Test
    void importRejectsBadAmountAndNegative() {
        String bad = "outTradeNo,channelTradeNo,amount,paidAt\nPAY1,TXN1,abc,\n";
        BizException e1 = assertThrows(BizException.class,
                () -> service.importCsv("mock", DAY, null, csv(bad), "admin"));
        assertTrue(e1.getMessage().contains("金额格式不正确"));

        String negative = "outTradeNo,channelTradeNo,amount,paidAt\nPAY1,TXN1,-1.00,\n";
        BizException e2 = assertThrows(BizException.class,
                () -> service.importCsv("mock", DAY, null, csv(negative), "admin"));
        assertTrue(e2.getMessage().contains("不能为负"));
    }

    @Test
    void importRejectsEmptyAndOversizeFile() {
        BizException e1 = assertThrows(BizException.class,
                () -> service.importCsv("mock", DAY, null, new byte[0], "admin"));
        assertTrue(e1.getMessage().contains("文件为空"));

        BizException e2 = assertThrows(BizException.class,
                () -> service.importCsv("mock", DAY, null, new byte[2 * 1024 * 1024 + 1], "admin"));
        assertTrue(e2.getMessage().contains("2MB"));
    }

    @Test
    void importRejectsMoreThanMaxRows() {
        StringBuilder body = new StringBuilder("outTradeNo,channelTradeNo,amount,paidAt\n");
        for (int i = 0; i < 5001; i++) {
            body.append("P").append(i).append(",T").append(i).append(",1.00,\n");
        }

        BizException e = assertThrows(BizException.class,
                () -> service.importCsv("mock", DAY, null, csv(body.toString()), "admin"));

        assertTrue(e.getMessage().contains("5000"));
    }

    // ---------- 导出 ----------

    @Test
    void exportBuildsElevenColumnsWithBom() {
        ReconBatch batch = new ReconBatch();
        batch.setId(1L);
        batch.setReconNo("RC20261223000001");
        batch.setChannel("mock");
        batch.setReconDate(DAY);
        insertedBatch.set(batch);
        ReconDiff diff = new ReconDiff();
        diff.setId(2L);
        diff.setDiffType(ReconService.DIFF_AMOUNT_MISMATCH);
        diff.setPayNo("PAY1");
        diff.setOrderNo("Y1");
        diff.setChannelTradeNo("MOCKPAY1");
        diff.setLocalAmount(new BigDecimal("100.00"));
        diff.setChannelAmount(new BigDecimal("100.01"));
        diff.setDiffAmount(new BigDecimal("0.01"));
        when(diffMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(diff)));

        byte[] bytes = service.exportDiffs(1L);

        String text = new String(bytes, StandardCharsets.UTF_8);
        assertTrue(text.startsWith(CsvCodec.BOM));
        String[] lines = text.substring(1).split("\n");
        assertEquals(2, lines.length);
        assertEquals(11, lines[0].split(",").length);
        assertTrue(lines[0].startsWith("reconNo,channel,reconDate,diffType,diffTypeLabel"));
        assertTrue(lines[1].contains("金额不符"));
        assertTrue(lines[1].endsWith("100.00,100.01,0.01"));
    }

    // ---------- 列表 ----------

    @Test
    void pageWithoutChannelFilterDoesNotThrow() {
        // 不带 channel 时不能走 normalizeChannel（它会以「支付渠道不能为空」抛业务错误），
        // 这段曾经在 e2e 里暴露成「账期区间过滤报支付渠道不能为空」。
        when(batchMapper.selectPage(any(), any())).thenReturn(new Page<>(1, 20, 0));

        PageResult<ReconBatchView> page = service.page(null, 9, DAY, DAY, 1, 20);

        assertEquals(0, page.getTotal());
        ArgumentCaptor<LambdaQueryWrapper<ReconBatch>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(batchMapper).selectPage(any(), captor.capture());
        assertFalse(captor.getValue().getSqlSegment().toLowerCase().contains("channel"),
                captor.getValue().getSqlSegment());
    }

    @Test
    void pageNormalizesChannelToLowerCase() {
        when(batchMapper.selectPage(any(), any())).thenReturn(new Page<>(1, 20, 0));

        service.page("  MOCK ", null, null, null, 1, 20);

        ArgumentCaptor<LambdaQueryWrapper<ReconBatch>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(batchMapper).selectPage(any(), captor.capture());
        // Lambda 条件要等 SQL 片段生成后参数才进 paramNameValuePairs，所以先取一次片段
        assertTrue(captor.getValue().getSqlSegment().toLowerCase().contains("channel"),
                captor.getValue().getSqlSegment());
        assertTrue(captor.getValue().getParamNameValuePairs().containsValue("mock"),
                String.valueOf(captor.getValue().getParamNameValuePairs()));
    }
}
