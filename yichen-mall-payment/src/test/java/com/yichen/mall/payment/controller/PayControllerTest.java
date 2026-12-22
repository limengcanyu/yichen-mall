package com.yichen.mall.payment.controller;

import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.payment.service.DiffPayNotifyService;
import com.yichen.mall.payment.service.PaymentService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 支付接口：用户侧三个端点读当前登录人、回调端点透传渠道与原文、旧入口保留。
 *
 * <p>这里不挂 {@code GlobalExceptionHandler}：回调要原样返回 {@code success}/{@code fail} 纯文本，
 * 挂上 advice 也不会影响字符串返回值，但保持最小装配更贴近 Controller 职责边界。
 */
class PayControllerTest {

    private PaymentService paymentService;
    private DiffPayNotifyService diffPayNotifyService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        paymentService = mock(PaymentService.class);
        diffPayNotifyService = mock(DiffPayNotifyService.class);
        mvc = MockMvcBuilders
                .standaloneSetup(new PayController(paymentService, diffPayNotifyService))
                .build();
        LoginContext.set(new LoginContext.LoginUser(5L, "13800138000", "MEMBER"));
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
    }

    @Test
    void createPassesCurrentUserAndRequest() throws Exception {
        when(paymentService.createPayment(5L, 9L, "mock")).thenReturn(Map.of("payNo", "P1"));

        mvc.perform(post("/api/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":9,\"channel\":\"mock\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.payNo").value("P1"));

        verify(paymentService).createPayment(5L, 9L, "mock");
    }

    @Test
    void confirmCarriesManualCallbackBody() throws Exception {
        when(paymentService.confirmByUser(eq(5L), eq("P1"), any())).thenReturn(Map.of("status", 1));

        mvc.perform(post("/api/payments/P1/confirm"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(1));

        verify(paymentService).confirmByUser(5L, "P1", "{\"payNo\":\"P1\",\"source\":\"manual-confirm\"}");
    }

    @Test
    void detailScopesToOneUser() throws Exception {
        when(paymentService.getByPayNo(5L, "P1")).thenReturn(Map.of("payNo", "P1", "status", 0));

        mvc.perform(get("/api/payments/P1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(0));
    }

    @Test
    void notifyReturnsPlainText() throws Exception {
        when(paymentService.handleNotify("mock", "body")).thenReturn("success");

        mvc.perform(post("/api/payments/notify/mock")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("body"))
                .andExpect(status().isOk())
                .andExpect(content().string("success"));
    }

    @Test
    void diffPayNotifyDelegates() throws Exception {
        when(diffPayNotifyService.handle("mock", "body")).thenReturn("fail");

        mvc.perform(post("/api/payments/notify/diff/mock")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("body"))
                .andExpect(status().isOk())
                .andExpect(content().string("fail"));
    }

    @Test
    void legacyMockPayKeepsOldEntry() throws Exception {
        when(paymentService.mockPay(anyLong(), eq(9L))).thenReturn(Map.of("status", 1));

        mvc.perform(put("/api/orders/9/pay"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(1));

        verify(paymentService).mockPay(5L, 9L);
    }
}
