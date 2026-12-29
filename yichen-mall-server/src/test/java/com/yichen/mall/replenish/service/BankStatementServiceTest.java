package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.replenish.dto.BankStatementRequests;
import com.yichen.mall.replenish.dto.BankStatementViews;
import com.yichen.mall.replenish.dto.PaymentAccountViews;
import com.yichen.mall.replenish.entity.BankStatement;
import com.yichen.mall.replenish.entity.BankStatementLine;
import com.yichen.mall.replenish.mapper.AccountFlowRow;
import com.yichen.mall.replenish.mapper.BankStatementLineMapper;
import com.yichen.mall.replenish.mapper.BankStatementLineRow;
import com.yichen.mall.replenish.mapper.BankStatementMapper;
import com.yichen.mall.replenish.mapper.BankStatementRow;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 银行对账（M76）：导入校验与落库、自动勾对三分类守恒、手工勾对三条边界、定稿两条前置与幂等、
 * 删除两条前置、导出 13 列带 BOM、定稿后勾对冻结。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BankStatementServiceTest {

    private static final long STMT_ID = 31L;
    private static final long ACCOUNT_ID = 7L;
    private static final long LINE_ID = 101L;
    private static final LocalDate FROM = LocalDate.of(2026, 12, 1);
    private static final LocalDate TO = LocalDate.of(2026, 12, 28);

    private static final String CSV = "txnDate,direction,amount,balanceAfter,counterparty,summary,bankTxnNo\n"
            + "2026-12-05,2,300.00,44200.00,华东数码,货款,BK01\n"
            + "2026-12-06,1,500.00,44700.00,买家,回款,BK02\n";

    @Mock
    private BankStatementMapper statementMapper;

    @Mock
    private BankStatementLineMapper lineMapper;

    @Mock
    private PaymentAccountMapper accountMapper;

    @Mock
    private PaymentAccountService accountService;

    private BankStatementService service;

    /** LambdaQueryWrapper 需要实体元数据缓存；纯单测无 Spring 容器，手动初始化。 */
    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, BankStatementLine.class);
        TableInfoHelper.initTableInfo(assistant, BankStatement.class);
    }

    @BeforeEach
    void setUp() {
        service = new BankStatementService(statementMapper, lineMapper, accountMapper, accountService,
                new BankStatementCsv(new CsvCodec()), new CsvCodec());
        when(accountMapper.selectRow(ACCOUNT_ID)).thenReturn(accountRow());
        when(accountService.rangeSummary(any(PaymentAccountRow.class), any(), any())).thenReturn(
                new PaymentAccountViews.RangeSummary(ACCOUNT_ID, FROM, TO, new BigDecimal("44200.00"),
                        new BigDecimal("500.00"), new BigDecimal("300.00"), new BigDecimal("44320.00"),
                        new BigDecimal("500.00"), new BigDecimal("300.00"), BigDecimal.ZERO, BigDecimal.ZERO,
                        BigDecimal.ZERO, 28));
        when(lineMapper.selectLines(STMT_ID)).thenReturn(List.of());
        when(lineMapper.selectOpenFlows(anyLong(), any(), any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of());
        when(accountMapper.selectFlows(anyLong(), any(), any(), any(), anyLong(), anyLong()))
                .thenReturn(List.of());
        when(statementMapper.selectById(STMT_ID)).thenReturn(statement(BankStatement.STATUS_OPEN));
    }

    // ---------- 导入 ----------

    @Test
    void previewWarnsWhenAccountDisabledButKeepsValid() {
        when(accountMapper.selectRow(ACCOUNT_ID)).thenReturn(accountRow(2));
        BankStatementViews.Preview preview = service.preview(ACCOUNT_ID, CSV.getBytes(StandardCharsets.UTF_8));
        assertTrue(preview.valid());
        assertFalse(preview.accountEnabled());
        assertTrue(preview.warnings().get(0).contains("已停用"));
        assertEquals(2, preview.lineCount());
        assertEquals(new BigDecimal("44700.00"), preview.statementBalance());
    }

    @Test
    void previewReportsFirstCsvError() {
        String bad = "txnDate,direction,amount\n2026-12-05,2,300.00\n";
        BankStatementViews.Preview preview = service.preview(ACCOUNT_ID, bad.getBytes(StandardCharsets.UTF_8));
        assertFalse(preview.valid());
        assertTrue(preview.errors().get(0).contains("表头必须包含"));
    }

    @Test
    void previewRejectsEmptyAndOversizeFile() {
        BizException empty = assertThrows(BizException.class, () -> service.preview(ACCOUNT_ID, new byte[0]));
        assertTrue(empty.getMessage().contains("请上传对账单文件"));

        BizException big = assertThrows(BizException.class,
                () -> service.preview(ACCOUNT_ID, new byte[(int) BankMatchRules.MAX_FILE_BYTES + 1]));
        assertTrue(big.getMessage().contains("不能超过 2MB"));
    }

    @Test
    void previewRequiresAccount() {
        BizException e = assertThrows(BizException.class, () -> service.preview(null, CSV.getBytes()));
        assertTrue(e.getMessage().contains("请选择对账账户"));
    }

    @Test
    void createWritesBatchAndLinesWithSnapshotFields() {
        AtomicReference<BankStatement> inserted = new AtomicReference<>();
        doAnswer(inv -> {
            BankStatement entity = inv.getArgument(0);
            entity.setId(STMT_ID);
            inserted.set(entity);
            return 1;
        }).when(statementMapper).insert(any(BankStatement.class));
        when(statementMapper.countNo(anyString())).thenReturn(0L);

        BankStatementViews.Detail detail = service.create(ACCOUNT_ID, "12 月对账单", CSV.getBytes(), "admin");

        BankStatement saved = inserted.get();
        assertTrue(saved.getBatchNo().startsWith("BD"));
        assertEquals(ACCOUNT_ID, saved.getAccountId());
        assertEquals("AC0001", saved.getAccountCode());
        assertEquals(FROM.plusDays(4), saved.getPeriodFrom());
        assertEquals(FROM.plusDays(5), saved.getPeriodTo());
        assertEquals(2, saved.getLineCount());
        assertEquals(new BigDecimal("44700.00"), saved.getStatementBalance());
        assertEquals("admin", saved.getCreatedBy());
        assertEquals(2, detail.batch().lineCount());
        verify(lineMapper, org.mockito.Mockito.times(2)).insert(any(BankStatementLine.class));
    }

    @Test
    void createSkipsOccupiedBatchNo() {
        when(statementMapper.countNo(anyString())).thenAnswer(inv ->
                inv.getArgument(0).toString().endsWith("000001") ? 1L : 0L);
        AtomicReference<BankStatement> inserted = new AtomicReference<>();
        doAnswer(inv -> {
            BankStatement entity = inv.getArgument(0);
            entity.setId(STMT_ID);
            inserted.set(entity);
            return 1;
        }).when(statementMapper).insert(any(BankStatement.class));

        service.create(ACCOUNT_ID, null, CSV.getBytes(), "admin");
        assertTrue(inserted.get().getBatchNo().endsWith("000002"));
    }

    @Test
    void createRejectsCsvErrorsAndLongRemark() {
        String bad = "txnDate,direction,amount\n2026-12-05,2,300.00\n";
        BizException csvError = assertThrows(BizException.class,
                () -> service.create(ACCOUNT_ID, null, bad.getBytes(), "admin"));
        assertTrue(csvError.getMessage().contains("表头必须包含"));

        BizException remark = assertThrows(BizException.class,
                () -> service.create(ACCOUNT_ID, "备".repeat(256), CSV.getBytes(), "admin"));
        assertTrue(remark.getMessage().contains("备注最多 255 字"));
        verify(statementMapper, never()).insert(any(BankStatement.class));
    }

    // ---------- 列表与详情 ----------

    @Test
    void listNormalizesStatusAndFillsKpi() {
        when(statementMapper.selectRows(eq(ACCOUNT_ID), eq(null), any(), any(), anyLong(), anyLong()))
                .thenReturn(List.of(row(BankStatement.STATUS_OPEN)));
        when(statementMapper.countRows(eq(ACCOUNT_ID), eq(null), any(), any())).thenReturn(1L);
        when(statementMapper.countRows(eq(null), eq(null), eq(null), eq(null))).thenReturn(3L);
        when(statementMapper.countByStatus(BankStatement.STATUS_OPEN)).thenReturn(2L);
        when(statementMapper.countPendingLines()).thenReturn(5L);
        when(statementMapper.selectLatest()).thenReturn(row(BankStatement.STATUS_OPEN));

        BankStatementViews.ListView view = service.list(ACCOUNT_ID, "9", null, null, 1, 20);

        assertEquals(1, view.total());
        assertEquals(3L, view.totals().batchCount());
        assertEquals(2L, view.totals().openCount());
        assertEquals(5L, view.totals().pendingLines());
        assertEquals("BD20261229000001", view.totals().latestBatchNo());
        assertEquals("对账中", view.rows().get(0).statusLabel());
    }

    @Test
    void listRejectsReversedRange() {
        BizException e = assertThrows(BizException.class, () -> service.list(null, null, "2026-12-28", "2026-12-01", 1, 20));
        assertTrue(e.getMessage().contains("结束日期不能早于开始日期"));
        assertThrows(BizException.class, () -> service.list(null, null, "2026-13-01", null, 1, 20));
    }

    @Test
    void detailEnrichesMatchedLineAndSplitsBookOnly() {
        when(lineMapper.selectLines(STMT_ID)).thenReturn(List.of(
                line(1L, 2, "300.00", LocalDate.of(2026, 12, 5), 2, 9L, 2),
                line(2L, 1, "500.00", LocalDate.of(2026, 12, 6), null, null, null)));
        AccountFlowRow matched = flow(2, 9L, "PM20261205000001", 2, "300.00", LocalDate.of(2026, 12, 5), 0);
        when(accountMapper.selectFlows(anyLong(), any(), any(), any(), anyLong(), anyLong()))
                .thenReturn(List.of(matched));
        AccountFlowRow outside = flow(3, 21L, "EX20261230000001", 2, "88.00", LocalDate.of(2026, 12, 30), 0);
        AccountFlowRow inside = flow(2, 22L, "PM20261220000001", 2, "120.00", LocalDate.of(2026, 12, 20), 0);
        when(lineMapper.selectOpenFlows(anyLong(), any(), any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of(outside, inside));
        when(lineMapper.countMatched(STMT_ID)).thenReturn(1L);

        BankStatementViews.Detail detail = service.detail(STMT_ID);

        assertEquals(2, detail.lines().size());
        assertEquals("PM20261205000001", detail.lines().get(0).matchRefNo());
        assertEquals("手工", detail.lines().get(0).matchTypeLabel());
        assertNull(detail.lines().get(1).matchRefNo());
        assertEquals(1, detail.bookOnly().size());
        assertEquals("PM20261220000001", detail.bookOnly().get(0).refNo());
        assertEquals(1L, detail.batch().matchedCount());
        assertEquals(new BigDecimal("-120.00"), detail.reconcile().bookOnlyNet());
        assertEquals(new BigDecimal("500.00"), detail.reconcile().bankOnlyNet());
    }

    @Test
    void detailRejectsMissingStatement() {
        when(statementMapper.selectById(404L)).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> service.detail(404L));
        assertTrue(e.getMessage().contains("对账批次不存在"));
    }

    // ---------- 自动与手工勾对 ----------

    @Test
    void autoMatchCountsUniqueAmbiguousAndNoCandidate() {
        when(lineMapper.selectLines(STMT_ID)).thenReturn(List.of(
                line(1L, 2, "300.00", LocalDate.of(2026, 12, 5), null, null, null),
                line(2L, 1, "500.00", LocalDate.of(2026, 12, 6), null, null, null),
                line(3L, 2, "77.00", LocalDate.of(2026, 12, 7), null, null, null)));
        AccountFlowRow unique = flow(2, 9L, "PM01", 2, "300.00", LocalDate.of(2026, 12, 5), 0);
        AccountFlowRow dupA = flow(1, 11L, "PAY01", 1, "500.00", LocalDate.of(2026, 12, 6), 0);
        AccountFlowRow dupB = flow(1, 12L, "PAY02", 1, "500.00", LocalDate.of(2026, 12, 6), 0);
        when(lineMapper.selectOpenFlows(anyLong(), any(), any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of(unique, dupA, dupB));
        when(lineMapper.markMatched(eq(1L), eq(2), eq(9L), eq(BankStatementLine.MATCH_AUTO), any(), eq("admin")))
                .thenReturn(1);
        when(lineMapper.countLines(STMT_ID)).thenReturn(3L);
        when(lineMapper.countMatched(STMT_ID)).thenReturn(1L);

        BankStatementViews.AutoMatchResult result = service.autoMatch(STMT_ID, "admin");

        assertEquals(1, result.matched());
        assertEquals(1, result.ambiguous());
        assertEquals(1, result.noCandidate());
        assertEquals(2, result.remain());
    }

    @Test
    void autoMatchIsFrozenAfterSettle() {
        when(statementMapper.selectById(STMT_ID)).thenReturn(statement(BankStatement.STATUS_SETTLED));
        BizException e = assertThrows(BizException.class, () -> service.autoMatch(STMT_ID, "admin"));
        assertEquals("批次已定稿，请先取消定稿", e.getMessage());
    }

    @Test
    void candidatesRejectsForeignLineAndCapsAt20() {
        when(lineMapper.selectLine(404L)).thenReturn(null);
        assertThrows(BizException.class, () -> service.candidates(STMT_ID, 404L));

        when(lineMapper.selectLine(LINE_ID)).thenReturn(
                line(LINE_ID, 2, "300.00", LocalDate.of(2026, 12, 5), null, null, null));
        List<AccountFlowRow> flows = new java.util.ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            flows.add(flow(2, 100L + i, "PM" + i, 2, "300.00", LocalDate.of(2026, 12, 5), 0));
        }
        when(lineMapper.selectOpenFlows(anyLong(), any(), any(), any(), any(), any(), anyInt()))
                .thenReturn(flows);
        assertEquals(20, service.candidates(STMT_ID, LINE_ID).size());
    }

    @Test
    void matchRejectsUnknownFlowThenIdempotentRow() {
        when(lineMapper.selectLine(LINE_ID)).thenReturn(
                line(LINE_ID, 2, "300.00", LocalDate.of(2026, 12, 5), null, null, null));
        BankStatementRequests.Match request = new BankStatementRequests.Match(2, 99L);

        BizException missing = assertThrows(BizException.class, () -> service.match(LINE_ID, request, "admin"));
        assertTrue(missing.getMessage().contains("不存在、已撤销或已被其他对账批次勾对"));

        AccountFlowRow flow = flow(2, 99L, "PM099", 1, "300.00", LocalDate.of(2026, 12, 5), 0);
        when(lineMapper.selectOpenFlows(anyLong(), any(), any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of(flow));
        BizException direction = assertThrows(BizException.class, () -> service.match(LINE_ID, request, "admin"));
        assertTrue(direction.getMessage().contains("必须同账户、同方向、同金额"));

        AccountFlowRow right = flow(2, 99L, "PM099", 2, "299.00", LocalDate.of(2026, 12, 5), 0);
        when(lineMapper.selectOpenFlows(anyLong(), any(), any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of(right));
        BizException amount = assertThrows(BizException.class, () -> service.match(LINE_ID, request, "admin"));
        assertTrue(amount.getMessage().contains("必须同账户、同方向、同金额"));
    }

    @Test
    void matchSucceedsAndUnmatchRequiresMatchedRow() {
        when(lineMapper.selectLine(LINE_ID)).thenReturn(
                line(LINE_ID, 2, "300.00", LocalDate.of(2026, 12, 5), null, null, null));
        AccountFlowRow flow = flow(2, 99L, "PM099", 2, "300.00", LocalDate.of(2026, 12, 6), 0);
        when(lineMapper.selectOpenFlows(anyLong(), any(), any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of(flow));
        when(lineMapper.markMatched(eq(LINE_ID), eq(2), eq(99L), eq(BankStatementLine.MATCH_MANUAL), any(), eq("admin")))
                .thenReturn(1);
        BankStatementViews.Detail detail = service.match(LINE_ID, new BankStatementRequests.Match(2, 99L), "admin");
        assertEquals(STMT_ID, detail.batch().id());

        when(lineMapper.clearMatch(LINE_ID)).thenReturn(0);
        BizException e = assertThrows(BizException.class, () -> service.unmatch(LINE_ID));
        assertEquals("该行未勾对", e.getMessage());
    }

    // ---------- 定稿与删除 ----------

    @Test
    void settleRequiresStatementBalanceAndZeroVariance() {
        when(statementMapper.selectById(STMT_ID)).thenReturn(statement(BankStatement.STATUS_OPEN, null));
        BizException noBalance = assertThrows(BizException.class, () -> service.settle(STMT_ID, "admin"));
        assertTrue(noBalance.getMessage().contains("缺少银行期末余额"));

        when(statementMapper.selectById(STMT_ID)).thenReturn(statement(BankStatement.STATUS_OPEN,
                new BigDecimal("44500.00")));
        BizException variance = assertThrows(BizException.class, () -> service.settle(STMT_ID, "admin"));
        assertTrue(variance.getMessage().contains("本期仍有差额 180.00"));
        verify(statementMapper, never()).settle(anyLong(), anyString());
    }

    @Test
    void settleSucceedsWhenBalancedAndIsIdempotentWhenAlreadySettled() {
        BankStatement balanced = statement(BankStatement.STATUS_OPEN, new BigDecimal("44320.00"));
        when(statementMapper.selectById(STMT_ID)).thenReturn(balanced);
        when(statementMapper.settle(STMT_ID, "admin")).thenReturn(1);
        BankStatementViews.Detail detail = service.settle(STMT_ID, "admin");
        assertEquals(STMT_ID, detail.batch().id());
        verify(statementMapper).settle(STMT_ID, "admin");

        when(statementMapper.selectById(STMT_ID)).thenReturn(statement(BankStatement.STATUS_SETTLED,
                new BigDecimal("44320.00")));
        service.settle(STMT_ID, "admin");
        verify(statementMapper, org.mockito.Mockito.times(1)).settle(anyLong(), anyString());
    }

    @Test
    void unsettleIsIdempotentWhenOpen() {
        service.unsettle(STMT_ID);
        verify(statementMapper, never()).unsettle(anyLong());

        when(statementMapper.selectById(STMT_ID)).thenReturn(statement(BankStatement.STATUS_SETTLED));
        service.unsettle(STMT_ID);
        verify(statementMapper).unsettle(STMT_ID);
    }

    @Test
    void deleteRejectsSettledAndMatchedRows() {
        when(statementMapper.selectById(STMT_ID)).thenReturn(statement(BankStatement.STATUS_SETTLED));
        BizException settled = assertThrows(BizException.class, () -> service.delete(STMT_ID));
        assertTrue(settled.getMessage().contains("已定稿批次不能删除"));

        when(statementMapper.selectById(STMT_ID)).thenReturn(statement(BankStatement.STATUS_OPEN));
        when(lineMapper.countMatched(STMT_ID)).thenReturn(1L);
        BizException matched = assertThrows(BizException.class, () -> service.delete(STMT_ID));
        assertTrue(matched.getMessage().contains("请先取消勾对再删除批次"));
        verify(statementMapper, never()).deleteById(anyLong());
    }

    @Test
    void deleteRemovesLinesThenBatch() {
        when(statementMapper.selectById(STMT_ID)).thenReturn(statement(BankStatement.STATUS_OPEN));
        when(lineMapper.countMatched(STMT_ID)).thenReturn(0L);
        service.delete(STMT_ID);
        verify(lineMapper).delete(any());
        verify(statementMapper).deleteById(STMT_ID);
    }

    // ---------- 导出 ----------

    @Test
    void exportWritesThirteenColumnsWithBom() {
        when(lineMapper.selectLines(STMT_ID)).thenReturn(List.of(
                line(1L, 2, "300.00", LocalDate.of(2026, 12, 5), 2, 9L, 1),
                line(2L, 1, "500.00", LocalDate.of(2026, 12, 6), null, null, null)));
        AccountFlowRow matched = flow(2, 9L, "PM20261205000001", 2, "300.00", LocalDate.of(2026, 12, 5), 0);
        when(accountMapper.selectFlows(anyLong(), any(), any(), any(), anyLong(), anyLong()))
                .thenReturn(List.of(matched));

        String text = new String(service.export(STMT_ID), StandardCharsets.UTF_8);

        assertTrue(text.startsWith(CsvCodec.BOM));
        String[] lines = text.substring(1).trim().split("\n");
        assertEquals(3, lines.length);
        assertEquals("batchNo,accountCode,accountName,txnDate,direction,amount,balanceAfter,counterparty,"
                + "summary,bankTxnNo,matchSource,matchRefNo,matchType", lines[0]);
        assertTrue(lines[1].contains("支出"));
        assertTrue(lines[1].endsWith("采购付款,PM20261205000001,自动"));
        assertTrue(lines[2].endsWith(",,,"));
    }

    // ---------- 夹具 ----------

    private static PaymentAccountRow accountRow() {
        return accountRow(1);
    }

    private static PaymentAccountRow accountRow(int status) {
        return new PaymentAccountRow(ACCOUNT_ID, "AC0001", "招商银行基本户", 1, "招商银行", "6225", "wechat",
                new BigDecimal("50000.00"), LocalDate.of(2026, 1, 1), status, 10, null,
                BigDecimal.ZERO, 0L, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                new BigDecimal("44320.00"));
    }

    private static BankStatement statement(int status) {
        return statement(status, new BigDecimal("44500.00"));
    }

    private static BankStatement statement(int status, BigDecimal statementBalance) {
        BankStatement s = new BankStatement();
        s.setId(STMT_ID);
        s.setBatchNo("BD20261229000001");
        s.setAccountId(ACCOUNT_ID);
        s.setAccountCode("AC0001");
        s.setAccountName("招商银行基本户");
        s.setPeriodFrom(FROM);
        s.setPeriodTo(TO);
        s.setLineCount(2);
        s.setStatementBalance(statementBalance);
        s.setStatus(status);
        s.setCreatedBy("admin");
        s.setCreatedAt(LocalDateTime.now());
        s.setRemark("12 月对账单");
        return s;
    }

    private static BankStatementRow row(int status) {
        return new BankStatementRow(STMT_ID, "BD20261229000001", ACCOUNT_ID, "AC0001", "招商银行基本户",
                FROM, TO, 2, 1L, new BigDecimal("44500.00"), status, "admin", LocalDateTime.now(),
                null, "12 月对账单");
    }

    private static BankStatementLineRow line(Long id, int direction, String amount, LocalDate day,
                                             Integer matchSource, Long matchRefId, Integer matchType) {
        return new BankStatementLineRow(id, STMT_ID, day, direction, new BigDecimal(amount), null,
                "对方", "摘要", "BK" + id, matchSource, matchRefId, matchType,
                matchSource == null ? null : LocalDateTime.now(), matchSource == null ? null : "admin");
    }

    private static AccountFlowRow flow(int source, Long refId, String refNo, int direction, String amount,
                                       LocalDate day, Integer status) {
        return new AccountFlowRow(source, refId, refNo, day.atStartOfDay(), direction, new BigDecimal(amount),
                null, "对方", null, null, status, null, null, "账户", "备注", 0L);
    }
}
