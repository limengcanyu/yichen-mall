package com.yichen.mall.trade.controller;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.trade.dto.ShipImportItem;
import com.yichen.mall.trade.dto.ShipImportReport;
import com.yichen.mall.trade.dto.ShipImportResult;
import com.yichen.mall.trade.dto.ShipImportRow;
import com.yichen.mall.trade.service.ExportService;
import com.yichen.mall.trade.service.LogisticsTraceService;
import com.yichen.mall.trade.service.OrderService;
import com.yichen.mall.trade.service.ShipImportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端批量发货三端点：模板是二进制附件（不走 {@code R<T>}）、预览与执行透传、业务异常收敛成 400。
 */
class AdminOrderShipImportControllerTest {

    private ShipImportService shipImportService;
    private ExportService exportService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        shipImportService = mock(ShipImportService.class);
        exportService = mock(ExportService.class);
        mvc = MockMvcBuilders.standaloneSetup(new AdminOrderController(
                        mock(OrderService.class), mock(LogisticsTraceService.class), shipImportService,
                        exportService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void templateIsCsvAttachmentWithBom() throws Exception {
        byte[] body = ("\uFEFForderNo,company,trackingNo\n").getBytes(StandardCharsets.UTF_8);
        when(shipImportService.templateCsv()).thenReturn(body);
        when(shipImportService.templateFileName()).thenReturn("ship-import-template.csv");

        mvc.perform(get("/api/admin/orders/ship/import-template"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type",
                        org.hamcrest.Matchers.startsWith("text/csv")))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("ship-import-template.csv")))
                .andReturn().getResponse().getContentAsByteArray();
    }

    @Test
    void previewReturnsReport() throws Exception {
        ShipImportReport report = new ShipImportReport();
        ShipImportRow row = new ShipImportRow();
        row.setLine(2);
        row.setOrderNo("Y1");
        row.setValid(true);
        row.setItemCount(2);
        report.add(row);
        when(shipImportService.preview(any(byte[].class))).thenReturn(report);

        mvc.perform(multipart("/api/admin/orders/ship/import/preview")
                        .file(csvFile("orderNo,company,trackingNo\nY1,顺丰速运,SF1234567890\n")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.valid").value(1))
                .andExpect(jsonPath("$.data.invalid").value(0))
                .andExpect(jsonPath("$.data.totalItems").value(2))
                .andExpect(jsonPath("$.data.rows[0].orderNo").value("Y1"));
    }

    @Test
    void importReturnsSummary() throws Exception {
        when(shipImportService.execute(any(byte[].class))).thenReturn(ShipImportResult.of(List.of(
                ShipImportItem.of("Y1", 11L, ShipImportItem.SUCCESS, 2, "已发货（2 件）"),
                ShipImportItem.of("Y2", 12L, ShipImportItem.SKIPPED, 4, "订单当前状态为「已取消」，不可发货"))));

        mvc.perform(multipart("/api/admin/orders/ship/import")
                        .file(csvFile("orderNo,company,trackingNo\n")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.requested").value(2))
                .andExpect(jsonPath("$.data.succeeded").value(1))
                .andExpect(jsonPath("$.data.skipped").value(1))
                .andExpect(jsonPath("$.data.failed").value(0))
                .andExpect(jsonPath("$.data.items[0].statusAfter").value(2))
                .andExpect(jsonPath("$.data.items[1].message").value("订单当前状态为「已取消」，不可发货"));
    }

    @Test
    void emptyFileBecomesBusinessError() throws Exception {
        when(shipImportService.execute(any(byte[].class)))
                .thenThrow(new BizException("请上传 CSV 文件"));

        mvc.perform(multipart("/api/admin/orders/ship/import")
                        .file(csvFile("")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1000))
                .andExpect(jsonPath("$.msg").value("请上传 CSV 文件"));

        verify(shipImportService, never()).templateCsv();
    }


    @Test
    void exportReturnsCsvAttachment() throws Exception {
        byte[] body = "\uFEFForderNo,status\nY1,1\n".getBytes(StandardCharsets.UTF_8);
        when(exportService.exportOrders(any(), any(), any(), any())).thenReturn(body);
        when(exportService.ordersFileName()).thenReturn("orders-20261224-1530.csv");

        mvc.perform(get("/api/admin/orders/export").param("status", "1"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("text/csv")))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("orders-20261224-1530.csv")));
        verify(exportService).exportOrders(eq(1), any(), any(), any());
    }

    @Test
    void exportItemsReturnsCsvAttachment() throws Exception {
        byte[] body = "\uFEFForderNo,status\nY1,1\n".getBytes(StandardCharsets.UTF_8);
        when(exportService.exportOrderItems(any(), any(), any(), any())).thenReturn(body);
        when(exportService.orderItemsFileName()).thenReturn("order-items-20261224-1830.csv");

        mvc.perform(get("/api/admin/orders/items/export").param("orderNo", "Y2026"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("text/csv")))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("order-items-20261224-1830.csv")));
        verify(exportService).exportOrderItems(any(), eq("Y2026"), any(), any());
    }

    private static MockMultipartFile csvFile(String content) {
        return new MockMultipartFile("file", "ship.csv", "text/csv",
                content.getBytes(StandardCharsets.UTF_8));
    }
}
