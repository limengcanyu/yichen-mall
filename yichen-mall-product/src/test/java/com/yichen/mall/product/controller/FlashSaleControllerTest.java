package com.yichen.mall.product.controller;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.product.service.FlashSaleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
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
 * 限时折扣两端：买家只读进行中列表，管理端增删改与启停。
 */
class FlashSaleControllerTest {

    private FlashSaleService flashSaleService;
    private MockMvc mallMvc;
    private MockMvc adminMvc;

    @BeforeEach
    void setUp() {
        flashSaleService = mock(FlashSaleService.class);
        mallMvc = MockMvcBuilders.standaloneSetup(new FlashSaleController(flashSaleService))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        adminMvc = MockMvcBuilders.standaloneSetup(new AdminFlashSaleController(flashSaleService))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private static final String BODY = "{\"name\":\"限时抢\","
            + "\"startTime\":\"2026-12-22T00:00:00\",\"endTime\":\"2026-12-31T23:59:59\","
            + "\"items\":[{\"skuId\":1,\"promoPrice\":9.90}]}";

    @Test
    void mallListReturnsRunningSales() throws Exception {
        when(flashSaleService.mallList()).thenReturn(List.of(Map.of("id", 1, "name", "限时抢")));

        mallMvc.perform(get("/api/mall/flash-sales"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("限时抢"));
    }

    @Test
    void adminListPassesFilters() throws Exception {
        when(flashSaleService.adminList(1, "running")).thenReturn(List.of(Map.of("id", 1)));

        adminMvc.perform(get("/api/admin/flash-sales")
                        .param("enabled", "1").param("state", "running"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(1));

        adminMvc.perform(get("/api/admin/flash-sales"))
                .andExpect(status().isOk());
        verify(flashSaleService).adminList(null, null);
    }

    @Test
    void createUpdateStatusDelegate() throws Exception {
        when(flashSaleService.create(any())).thenReturn(11L);

        adminMvc.perform(post("/api/admin/flash-sales")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(jsonPath("$.data").value(11));

        adminMvc.perform(put("/api/admin/flash-sales/11")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(jsonPath("$.code").value(0));
        verify(flashSaleService).update(eq(11L), any());

        adminMvc.perform(put("/api/admin/flash-sales/11/status")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":0}"))
                .andExpect(jsonPath("$.code").value(0));
        verify(flashSaleService).updateStatus(11L, 0);
    }

    @Test
    void createSurfacesOverlapGuard() throws Exception {
        when(flashSaleService.create(any())).thenThrow(new BizException("与进行中的「限时抢」时间窗重叠"));

        adminMvc.perform(post("/api/admin/flash-sales")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(jsonPath("$.code").value(1000))
                .andExpect(jsonPath("$.msg").isNotEmpty());
    }

    @Test
    void createRejectsEmptyItemsBeforeService() throws Exception {
        adminMvc.perform(post("/api/admin/flash-sales")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"限时抢\"}"))
                .andExpect(jsonPath("$.code").value(400));

        verify(flashSaleService, never()).create(any());
    }

    @Test
    void statusRejectsMissingEnabled() throws Exception {
        adminMvc.perform(put("/api/admin/flash-sales/11/status")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(jsonPath("$.code").value(400));

        verify(flashSaleService, never()).updateStatus(any(), any(Integer.class));
    }

    @Test
    void updateSurfacesBizError() throws Exception {
        doThrow(new BizException("活动不存在")).when(flashSaleService).update(eq(99L), any());

        adminMvc.perform(put("/api/admin/flash-sales/99")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(jsonPath("$.code").value(1000));
    }
}
