package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.trade.dto.ShipContext;
import com.yichen.mall.trade.dto.ShipImportReport;
import com.yichen.mall.trade.dto.ShipImportResult;
import com.yichen.mall.trade.dto.ShipImportRow;
import com.yichen.mall.trade.dto.ShipRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 订单批量发货（M46）单测。
 *
 * <p>锁定五条不变量：文件级边界（表头/大小/行数）在解析阶段就拦、
 * 行级校验只报第一个错、状态不符与数据有错在结果里分成 SKIPPED 与 FAILED、
 * 预览绝不落库、执行逐行独立且不因一行失败中断。
 */
class ShipImportServiceTest {

    private static final String HEADER = "orderNo,company,trackingNo";

    private OrderService orderService;
    private ShipImportService service;

    @BeforeEach
    void setUp() {
        orderService = mock(OrderService.class);
        service = new ShipImportService(new CsvCodec(), orderService);
    }

    @Test
    void rejectsEmptyFile() {
        BizException e = assertThrows(BizException.class, () -> service.preview(new byte[0]));
        assertEquals("请上传 CSV 文件", e.getMessage());
    }

    @Test
    void rejectsOversizeFile() {
        byte[] big = new byte[2 * 1024 * 1024 + 1];
        BizException e = assertThrows(BizException.class, () -> service.preview(big));
        assertTrue(e.getMessage().contains("2MB"), e.getMessage());
    }

    @Test
    void rejectsMissingRequiredColumn() {
        BizException e = assertThrows(BizException.class,
                () -> service.preview(utf8("orderNo,company\nY1,顺丰速运\n")));
        assertEquals("缺少必需列：trackingNo，请使用导入模板", e.getMessage());
    }

    @Test
    void rejectsMoreThanFiveHundredRows() {
        StringBuilder text = new StringBuilder(HEADER).append('\n');
        for (int i = 0; i < 501; i++) {
            text.append("Y").append(i).append(",顺丰速运,SF").append(100000 + i).append('\n');
        }
        BizException e = assertThrows(BizException.class, () -> service.preview(utf8(text.toString())));
        assertEquals("单次最多导入 500 行，请分批导入", e.getMessage());
    }

    @Test
    void parsesBomCrlfAndLastLineWithoutNewline() {
        when(orderService.shipContexts(anyCollection()))
                .thenReturn(one("Y1", new ShipContext(11L, 1, 2, 0)));

        ShipImportReport report = service.preview(utf8("\uFEFF" + HEADER + "\r\n"
                + " Y1 , 顺丰速运 , sf1234567890 "));

        assertEquals(1, report.getTotal());
        assertEquals(1, report.getValid());
        assertEquals(0, report.getInvalid());
        assertEquals(2, report.getTotalItems());
        ShipImportRow row = report.getRows().get(0);
        assertEquals(2, row.getLine());
        assertEquals("Y1", row.getOrderNo());
        assertEquals("顺丰速运", row.getCompany());
        assertEquals("SF1234567890", row.getTrackingNo());
        assertEquals(11L, row.getOrderId());
        assertEquals("待发货", row.getStatusText());
        assertTrue(row.isValid());
        assertEquals("", row.getMessage());
    }

    @Test
    void skipsBlankLines() {
        when(orderService.shipContexts(anyCollection()))
                .thenReturn(one("Y2", new ShipContext(12L, 1, 1, 0)));

        ShipImportReport report = service.preview(utf8(HEADER + "\n\nY2,顺丰速运,SF1234567890\n\n"));

        assertEquals(1, report.getTotal());
        assertEquals(2, report.getRows().get(0).getLine(), "行号按 CsvCodec 的逻辑行（表头为第 1 行）");
    }

    @Test
    void rejectsBlankOrderNo() {
        ShipImportReport report = service.preview(utf8(HEADER + "\n,顺丰速运,SF1234567890\n"));

        assertEquals(0, report.getValid());
        assertEquals(1, report.getInvalid());
        assertEquals("订单号不能为空", report.getRows().get(0).getMessage());
        verify(orderService, never()).shipContexts(anyCollection());
    }

    @Test
    void rejectsDuplicateOrderNoInFile() {
        when(orderService.shipContexts(anyCollection()))
                .thenReturn(one("Y1", new ShipContext(11L, 1, 1, 0)));
        ShipImportReport report = service.preview(utf8(HEADER
                + "\nY1,顺丰速运,SF1234567890"
                + "\nY1,中通快递,ZT1234567890\n"));

        assertEquals(1, report.getInvalid());
        ShipImportRow duplicate = report.getRows().get(1);
        assertEquals(3, duplicate.getLine());
        assertEquals("订单号在本文件中重复出现：Y1", duplicate.getMessage());
    }

    @Test
    void rejectsDuplicateTrackingNoInFile() {
        when(orderService.shipContexts(anyCollection()))
                .thenReturn(one("Y1", new ShipContext(11L, 1, 1, 0)));
        ShipImportReport report = service.preview(utf8(HEADER
                + "\nY1,顺丰速运,SF1234567890"
                + "\nY2,中通快递,sf1234567890\n"));

        assertEquals(1, report.getInvalid());
        assertEquals("运单号在本文件中重复出现：SF1234567890",
                report.getRows().get(1).getMessage());
    }

    @Test
    void rejectsUnknownOrder() {
        when(orderService.shipContexts(anyCollection())).thenReturn(Map.of());

        ShipImportReport report = service.preview(utf8(HEADER + "\nY9,顺丰速运,SF1234567890\n"));

        ShipImportRow row = report.getRows().get(0);
        assertFalse(row.isValid());
        assertEquals("订单不存在：Y9", row.getMessage());
        assertNull(row.getOrderId());
    }

    @Test
    void rejectsOrderInWrongStatus() {
        when(orderService.shipContexts(anyCollection()))
                .thenReturn(one("Y1", new ShipContext(11L, 4, 2, 0)));

        ShipImportRow row = service.preview(utf8(HEADER + "\nY1,顺丰速运,SF1234567890\n")).getRows().get(0);

        assertFalse(row.isValid());
        assertEquals("订单当前状态为「已取消」，不可发货", row.getMessage());
        assertEquals(11L, row.getOrderId());
        assertEquals("已取消", row.getStatusText());
    }

    @Test
    void rejectsPartiallyShippedOrder() {
        when(orderService.shipContexts(anyCollection()))
                .thenReturn(one("Y1", new ShipContext(11L, 2, 3, 1)));

        ShipImportRow row = service.preview(utf8(HEADER + "\nY1,顺丰速运,SF1234567890\n")).getRows().get(0);

        assertEquals("已部分发货，请在订单详情继续追加包裹", row.getMessage());
        assertEquals(1, row.getShippedItemCount());
        assertEquals(3, row.getItemCount());
    }

    @Test
    void rejectsFullyShippedOrder() {
        when(orderService.shipContexts(anyCollection()))
                .thenReturn(one("Y1", new ShipContext(11L, 2, 3, 3)));

        assertEquals("订单当前状态为「已发货」，不可发货",
                service.preview(utf8(HEADER + "\nY1,顺丰速运,SF1234567890\n")).getRows().get(0).getMessage());
    }

    @Test
    void rejectsOrderWithoutItems() {
        when(orderService.shipContexts(anyCollection()))
                .thenReturn(one("Y1", new ShipContext(11L, 1, 0, 0)));

        assertEquals("订单没有可发货的明细",
                service.preview(utf8(HEADER + "\nY1,顺丰速运,SF1234567890\n")).getRows().get(0).getMessage());
    }

    @Test
    void rejectsOverlongCompany() {
        String company = "顺".repeat(33);
        ShipImportRow row = service.preview(utf8(HEADER + "\nY1," + company + ",SF1234567890\n")).getRows().get(0);

        assertEquals("快递公司名称过长", row.getMessage());
    }

    @Test
    void rejectsIllegalTrackingNo() {
        ShipImportRow tooShort = service.preview(utf8(HEADER + "\nY1,顺丰速运,SF1\n")).getRows().get(0);
        assertEquals("运单号长度需在 4–64 位之间", tooShort.getMessage());

        ShipImportRow badChar = service.preview(utf8(HEADER + "\nY2,顺丰速运,SF_1234\n")).getRows().get(0);
        assertEquals("运单号只能包含字母、数字与短横线", badChar.getMessage());
    }

    @Test
    void previewNeverShips() {
        when(orderService.shipContexts(anyCollection()))
                .thenReturn(one("Y1", new ShipContext(11L, 1, 1, 0)));

        service.preview(utf8(HEADER + "\nY1,顺丰速运,SF1234567890\n"));

        verify(orderService, never()).ship(anyLong(), any());
    }

    @Test
    void executeReportsSuccessSkippedAndFailed() {
        Map<String, ShipContext> contexts = new HashMap<>();
        contexts.put("Y1", new ShipContext(11L, 1, 2, 0));
        contexts.put("Y2", new ShipContext(12L, 4, 1, 0));
        when(orderService.shipContexts(anyCollection())).thenReturn(contexts);

        ShipImportResult result = service.execute(utf8(HEADER
                + "\nY1,顺丰速运,SF1234567890"
                + "\nY2,中通快递,ZT1234567890"
                + "\nY3,韵达速递,YD1234567890\n"));

        assertEquals(3, result.getRequested());
        assertEquals(1, result.getSucceeded());
        assertEquals(1, result.getSkipped());
        assertEquals(1, result.getFailed());
        assertEquals("Y1", result.getItems().get(0).getOrderNo(), "结果保持文件行顺序");
        assertEquals("SUCCESS", result.getItems().get(0).getResult());
        assertEquals(2, result.getItems().get(0).getStatusAfter());
        assertEquals("已发货（2 件）", result.getItems().get(0).getMessage());
        assertEquals("SKIPPED", result.getItems().get(1).getResult());
        assertEquals("订单当前状态为「已取消」，不可发货", result.getItems().get(1).getMessage());
        assertEquals("FAILED", result.getItems().get(2).getResult());
        assertEquals("订单不存在：Y3", result.getItems().get(2).getMessage());

        ArgumentCaptor<ShipRequest> captor = ArgumentCaptor.forClass(ShipRequest.class);
        verify(orderService).ship(eq(11L), captor.capture());
        assertEquals("顺丰速运", captor.getValue().getCompany());
        assertEquals("SF1234567890", captor.getValue().getTrackingNo());
    }

    @Test
    void executeTurnsBizExceptionIntoFailure() {
        when(orderService.shipContexts(anyCollection()))
                .thenReturn(one("Y1", new ShipContext(11L, 1, 1, 0)));
        doThrow(new BizException("订单状态已变更，请刷新后重试"))
                .when(orderService).ship(eq(11L), any());

        ShipImportResult result = service.execute(utf8(HEADER + "\nY1,顺丰速运,SF1234567890\n"));

        assertEquals(1, result.getFailed());
        assertEquals("FAILED", result.getItems().get(0).getResult());
        assertEquals("订单状态已变更，请刷新后重试", result.getItems().get(0).getMessage());
    }

    @Test
    void executeCollapsesUnknownException() {
        when(orderService.shipContexts(anyCollection()))
                .thenReturn(one("Y1", new ShipContext(11L, 1, 1, 0)));
        doThrow(new IllegalStateException("db down")).when(orderService).ship(eq(11L), any());

        ShipImportResult result = service.execute(utf8(HEADER + "\nY1,顺丰速运,SF1234567890\n"));

        assertEquals(1, result.getFailed());
        assertEquals("发货失败，请稍后重试", result.getItems().get(0).getMessage());
    }

    @Test
    void executeKeepsGoingAfterOneFailure() {
        Map<String, ShipContext> contexts = new HashMap<>();
        contexts.put("Y1", new ShipContext(11L, 1, 1, 0));
        contexts.put("Y2", new ShipContext(12L, 1, 1, 0));
        when(orderService.shipContexts(anyCollection())).thenReturn(contexts);
        doThrow(new BizException("boom")).when(orderService).ship(eq(11L), any());

        ShipImportResult result = service.execute(utf8(HEADER
                + "\nY1,顺丰速运,SF1234567890"
                + "\nY2,中通快递,ZT1234567890\n"));

        assertEquals(1, result.getFailed());
        assertEquals(1, result.getSucceeded());
        verify(orderService).ship(eq(12L), any());
    }

    @Test
    void templateCarriesBomAndHeaders() {
        byte[] body = service.templateCsv();
        String text = new String(body, StandardCharsets.UTF_8);

        assertTrue(text.startsWith(CsvCodec.BOM), "模板必须带 UTF-8 BOM，否则 Excel 打开中文乱码");
        String[] lines = text.substring(CsvCodec.BOM.length()).split("\n");
        assertEquals(HEADER, lines[0]);
        assertEquals(3, lines.length, "表头 + 2 行示例");
        assertEquals("ship-import-template.csv", service.templateFileName());
    }

    // ---------------------------------------------------------------- helpers

    private static Map<String, ShipContext> one(String orderNo, ShipContext context) {
        Map<String, ShipContext> map = new HashMap<>();
        map.put(orderNo, context);
        return map;
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
