package com.yichen.mall.refundanalysis.controller;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.refundanalysis.dto.RefundAnalysisViews;
import com.yichen.mall.refundanalysis.service.RefundAnalysisService;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 售后归因控制器（M87）：三个端点路由、参数原样透传、CSV 走二进制下载而不是 {@code R<T>}。
 *
 * <p>关键约定：{@code from / to} 必填但收 {@code String}（非法日期由服务层报「日期格式不正确」，
 * 不许在 Web 层变成 400/500）；{@code type / reasonCode / keyword / limit} 全部 {@code required=false}
 * 且原样透传，归一与报错都归服务层管（同 M60 / M63 / M68）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AdminRefundAnalysisControllerTest {

    @Mock
    private RefundAnalysisService refundAnalysisService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                new AdminRefundAnalysisController(refundAnalysisService)).build();
    }

    @Test
    void summaryPassesFiltersThroughAndWrapsInR() throws Exception {
        when(refundAnalysisService.summary(any(), any(), any(), any())).thenReturn(summary());

        mockMvc.perform(get("/api/admin/refund-analysis/summary")
                        .param("from", "2026-12-03")
                        .param("to", "2027-01-01")
                        .param("type", "2")
                        .param("reasonCode", "QUALITY_ISSUE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.refundCount").value(12))
                .andExpect(jsonPath("$.data.refundQty").value(15))
                .andExpect(jsonPath("$.data.refundAmount").value(820.00))
                .andExpect(jsonPath("$.data.skuAmount").value(851.00))
                .andExpect(jsonPath("$.data.amountGap").value(31.00))
                .andExpect(jsonPath("$.data.exchangeQty").value(3))
                .andExpect(jsonPath("$.data.unclassifiedCount").value(2))
                .andExpect(jsonPath("$.data.reasons[0].code").value("QUALITY_ISSUE"))
                .andExpect(jsonPath("$.data.reasons[0].ratio").value(40.0))
                .andExpect(jsonPath("$.data.reasons[1].code").value(""));

        verify(refundAnalysisService).summary("2026-12-03", "2027-01-01", "2", "QUALITY_ISSUE");
    }

    @Test
    void summaryWorksWithoutOptionalFilters() throws Exception {
        when(refundAnalysisService.summary(any(), any(), isNull(), isNull())).thenReturn(summary());

        mockMvc.perform(get("/api/admin/refund-analysis/summary")
                        .param("from", "2026-12-03")
                        .param("to", "2027-01-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reasons.length()").value(2));

        verify(refundAnalysisService).summary(eq("2026-12-03"), eq("2027-01-01"), isNull(), isNull());
    }

    @Test
    void missingDatesAreNotInterceptedByWebLayer() throws Exception {
        // from / to 声明成 required=false 收 String：缺参必须原样交给服务层（让它与「格式非法」同一条
        // 文案），不能在 Web 层变成 400「Required parameter 'from' is not present」。
        // 本用例只验「Web 层不拦截 + 参数原样透传」；缺参 → 用户看到「日期格式不正确」的整链路由
        // 第 61 套 e2e 在真机上覆盖（那里有全局异常处理器把 BizException 包成 R{code:1000}）。
        when(refundAnalysisService.summary(isNull(), any(), isNull(), isNull()))
                .thenThrow(new BizException("日期格式不正确"));

        ServletException thrown = assertThrows(ServletException.class,
                () -> mockMvc.perform(get("/api/admin/refund-analysis/summary").param("to", "2027-01-01")));
        assertTrue(thrown.getCause() instanceof BizException);
        assertEquals("日期格式不正确", thrown.getCause().getMessage());

        verify(refundAnalysisService).summary(isNull(), eq("2027-01-01"), isNull(), isNull());
    }

    @Test
    void skusPassesKeywordAndLimitThrough() throws Exception {
        when(refundAnalysisService.skus(any(), any(), any(), any(), any(), any())).thenReturn(ranking());

        mockMvc.perform(get("/api/admin/refund-analysis/skus")
                        .param("from", "2026-12-03")
                        .param("to", "2027-01-01")
                        .param("type", "3")
                        .param("reasonCode", "UNCLASSIFIED")
                        .param("keyword", "T恤")
                        .param("limit", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(9))
                .andExpect(jsonPath("$.data.truncated").value(true))
                .andExpect(jsonPath("$.data.amountTotal").value(851.00))
                .andExpect(jsonPath("$.data.rows[0].skuNo").value("SP000009-0001"))
                .andExpect(jsonPath("$.data.rows[0].supplierId").value(3))
                .andExpect(jsonPath("$.data.rows[0].topReason").value("QUALITY_ISSUE"));

        verify(refundAnalysisService).skus("2026-12-03", "2027-01-01", "3", "UNCLASSIFIED", "T恤", "20");
    }

    @Test
    void exportReturnsCsvAttachmentInsteadOfR() throws Exception {
        byte[] body = "\uFEFFreasonCode,reasonName,skuNo\n".getBytes(StandardCharsets.UTF_8);
        when(refundAnalysisService.export(any(), any(), any(), any())).thenReturn(body);

        mockMvc.perform(get("/api/admin/refund-analysis/export")
                        .param("from", "2026-12-03")
                        .param("to", "2027-01-01")
                        .param("type", "2"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/csv;charset=UTF-8"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.startsWith("attachment; filename=\"refund-analysis-")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .bytes(body));

        verify(refundAnalysisService).export("2026-12-03", "2027-01-01", "2", null);
    }

    // ---------- 夹具 ----------

    private static RefundAnalysisViews.Summary summary() {
        return new RefundAnalysisViews.Summary(
                "2026-12-03", "2027-01-01", 12L, 15L,
                new BigDecimal("820.00"), new BigDecimal("851.00"), new BigDecimal("31.00"),
                7L, 3L, 2L,
                List.of(
                        new RefundAnalysisViews.Reason("QUALITY_ISSUE", "质量问题（破损 / 瑕疵）", 6L,
                                new BigDecimal("320.00"), 5L, 3L, new BigDecimal("40.0")),
                        new RefundAnalysisViews.Reason("", "未分类", 2L,
                                new BigDecimal("100.00"), 2L, 1L, new BigDecimal("13.3"))));
    }

    private static RefundAnalysisViews.SkuRanking ranking() {
        return new RefundAnalysisViews.SkuRanking(
                List.of(new RefundAnalysisViews.Sku(12L, "SP000009-0001", "浅灰", "纯棉短袖 T 恤",
                        3L, "杭州锦程纺织", 4L, new BigDecimal("156.00"), 3L, "2026-12-28 10:11",
                        "QUALITY_ISSUE", "质量问题（破损 / 瑕疵）")),
                9L, true, new BigDecimal("851.00"));
    }
}
