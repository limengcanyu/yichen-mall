package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.trade.dto.SettlementView;
import com.yichen.mall.trade.service.ExportService;
import com.yichen.mall.trade.service.SettlementService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端结算端点（M51）：列表透传、生成入参校验、确认/作废的操作人留痕。
 */
class AdminSettlementControllerTest {

    private SettlementService settlementService;
    private ExportService exportService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        settlementService = mock(SettlementService.class);
        exportService = mock(ExportService.class);
        mvc = MockMvcBuilders.standaloneSetup(new AdminSettlementController(settlementService, exportService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private static SettlementView view(int status) {
        return new SettlementView(1L, "ST20261224000001", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1),
                12, new BigDecimal("35999.00"), 1, new BigDecimal("3999.00"), new BigDecimal("32000.00"),
                new BigDecimal("0.0200"), new BigDecimal("640.00"), new BigDecimal("31360.00"),
                status, SettlementView.labelOf(status), null, null, "2026 年 11 月结算", false, null);
    }

    @Test
    void listWrapsPage() throws Exception {
        when(settlementService.page(eq(0), any(), any(), eq(1L), eq(20L)))
                .thenReturn(PageResult.of(1L, List.of(view(0))));

        mvc.perform(get("/api/admin/settlements").param("status", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].settleNo").value("ST20261224000001"))
                .andExpect(jsonPath("$.data.records[0].statusLabel").value("待确认"))
                .andExpect(jsonPath("$.data.records[0].partial").value(false));
    }

    @Test
    void createReturnsSettlement() throws Exception {
        when(settlementService.create(any())).thenReturn(view(0));

        mvc.perform(post("/api/admin/settlements")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periodStart\":\"2026-11-01\",\"periodEnd\":\"2026-12-01\","
                                + "\"remark\":\"2026 年 11 月结算\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.netGmv").value(32000.00))
                .andExpect(jsonPath("$.data.settleAmount").value(31360.00));
    }

    @Test
    void createRejectsMissingPeriod() throws Exception {
        mvc.perform(post("/api/admin/settlements")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periodStart\":\"2026-11-01\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("periodEnd 结算区间结束日期不能为空"));

        verify(settlementService, never()).create(any());
    }

    @Test
    void confirmPassesFallbackOperator() throws Exception {
        when(settlementService.confirm(eq(1L), eq("admin"))).thenReturn(view(1));

        mvc.perform(put("/api/admin/settlements/1/confirm"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.statusLabel").value("已确认"));
    }

    @Test
    void voidPassesRemark() throws Exception {
        when(settlementService.voidOne(eq(1L), eq("admin"), eq("金额口径调整"))).thenReturn(view(2));

        mvc.perform(put("/api/admin/settlements/1/void").param("remark", "金额口径调整"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(2))
                .andExpect(jsonPath("$.data.statusLabel").value("已作废"));
    }

    @Test
    void detailReturnsRecord() throws Exception {
        when(settlementService.detail(1L)).thenReturn(view(0));

        mvc.perform(get("/api/admin/settlements/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.commissionRate").value(0.0200))
                .andExpect(jsonPath("$.data.orderCount").value(12));
    }

    @Test
    void exportReturnsCsvAttachment() throws Exception {
        byte[] body = "\uFEFFsettleNo,periodStart\nST1,2026-11-01\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        when(exportService.exportSettlements(eq(1), any(), any())).thenReturn(body);
        when(exportService.settlementsFileName()).thenReturn("settlements-20261224-1530.csv");

        mvc.perform(get("/api/admin/settlements/export").param("status", "1"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Content-Type", org.hamcrest.Matchers.startsWith("text/csv")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Content-Disposition",
                                org.hamcrest.Matchers.containsString("settlements-20261224-1530.csv")));
        verify(exportService).exportSettlements(eq(1), any(), any());
    }

    @Test
    void exportOverLimitBecomesBusinessError() throws Exception {
        when(exportService.exportSettlements(any(), any(), any()))
                .thenThrow(new com.yichen.mall.common.exception.BizException(
                        "导出结果超过 5000 行上限，请缩小时间范围或筛选条件"));

        mvc.perform(get("/api/admin/settlements/export"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1000))
                .andExpect(jsonPath("$.msg").value("导出结果超过 5000 行上限，请缩小时间范围或筛选条件"));
    }
}
