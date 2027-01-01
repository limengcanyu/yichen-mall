package com.yichen.mall.trade.controller;

import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.trade.dto.BatchRefundItem;
import com.yichen.mall.trade.dto.BatchRefundRejectRequest;
import com.yichen.mall.trade.dto.BatchRefundRequest;
import com.yichen.mall.trade.dto.BatchRefundResult;
import com.yichen.mall.trade.service.AfterSaleCloseService;
import com.yichen.mall.trade.service.BatchRefundService;
import com.yichen.mall.trade.service.RefundDiffPayService;
import com.yichen.mall.trade.service.RefundService;
import com.yichen.mall.trade.service.ReturnTraceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端售后批量端点：三动作透传、入参校验在 Controller 层拦下、结果原样下发。
 */
class AdminRefundBatchControllerTest {

    private BatchRefundService batchRefundService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        batchRefundService = mock(BatchRefundService.class);
        mvc = MockMvcBuilders.standaloneSetup(new AdminRefundController(
                        mock(RefundService.class), mock(RefundDiffPayService.class),
                        mock(ReturnTraceService.class), batchRefundService,
                        mock(AfterSaleCloseService.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void approveReturnsSummary() throws Exception {
        when(batchRefundService.approve(any(), eq("admin"))).thenReturn(BatchRefundResult.of(List.of(
                BatchRefundItem.of(1L, "RF1", BatchRefundItem.SUCCESS, 1, "已退款"),
                BatchRefundItem.of(2L, "RF2", BatchRefundItem.SKIPPED, 1, "当前状态为「已退款」"))));

        mvc.perform(post("/api/admin/refunds/batch/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[1,2]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.requested").value(2))
                .andExpect(jsonPath("$.data.succeeded").value(1))
                .andExpect(jsonPath("$.data.skipped").value(1))
                .andExpect(jsonPath("$.data.failed").value(0))
                .andExpect(jsonPath("$.data.items[0].statusAfter").value(1))
                .andExpect(jsonPath("$.data.items[1].message").value("当前状态为「已退款」"));
    }

    @Test
    void approveRejectsEmptyIds() throws Exception {
        mvc.perform(post("/api/admin/refunds/batch/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(batchRefundService, never()).approve(any(), any());
    }

    @Test
    void approveRejectsMoreThanFiftyIds() throws Exception {
        String ids = String.join(",", java.util.stream.LongStream.rangeClosed(1, 51)
                .mapToObj(String::valueOf).toList());
        mvc.perform(post("/api/admin/refunds/batch/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[" + ids + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(batchRefundService, never()).approve(any(), any());
    }

    @Test
    void rejectPassesReasonThrough() throws Exception {
        when(batchRefundService.reject(any(), eq("admin")))
                .thenReturn(BatchRefundResult.of(List.of()));

        mvc.perform(post("/api/admin/refunds/batch/reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[7],\"rejectReason\":\"超过售后期限\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.requested").value(0));

        verify(batchRefundService).reject(any(BatchRefundRejectRequest.class), eq("admin"));
    }

    @Test
    void rejectRejectsBlankReason() throws Exception {
        mvc.perform(post("/api/admin/refunds/batch/reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[7],\"rejectReason\":\" \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(batchRefundService, never()).reject(any(), any());
    }

    @Test
    void rejectRejectsSingleCharReason() throws Exception {
        mvc.perform(post("/api/admin/refunds/batch/reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[7],\"rejectReason\":\"短\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(batchRefundService, never()).reject(any(), any());
    }

    @Test
    void receivePassesThrough() throws Exception {
        when(batchRefundService.receive(any(BatchRefundRequest.class), eq("admin")))
                .thenReturn(BatchRefundResult.of(List.of(
                        BatchRefundItem.of(5L, "RF5", BatchRefundItem.SUCCESS, 6, "已确认收货，等待补发"))));

        mvc.perform(post("/api/admin/refunds/batch/receive")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[5]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.succeeded").value(1))
                .andExpect(jsonPath("$.data.items[0].statusAfter").value(6));
    }
}
