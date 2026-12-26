package com.yichen.mall.product.controller;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.product.dto.StocktakeViews;
import com.yichen.mall.product.service.StocktakeReasonService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 盘点差异原因字典入口（M64）：方向过滤下传、DTO 边界（方向 1~3、排序 0~9999、名称 ≤16 字）、
 * 启停 DTO 必填、业务异常包装。
 *
 * <p>编码格式 / 重复 / 只改不改码 / 归因三道校验在 {@code StocktakeReasonServiceTest} 覆盖。
 */
class StocktakeReasonControllerTest {

    private StocktakeReasonService reasonService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reasonService = mock(StocktakeReasonService.class);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders
                .standaloneSetup(new StocktakeReasonController(reasonService))
                .setValidator(validator)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void listPassesDirection() throws Exception {
        when(reasonService.list(2)).thenReturn(List.of(view()));

        mvc.perform(get("/api/admin/stocktake-reasons").param("direction", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].code").value("LOST"))
                .andExpect(jsonPath("$.data[0].directionLabel").value("盘亏"));

        verify(reasonService).list(2);
    }

    @Test
    void listWithoutDirectionPassesNull() throws Exception {
        when(reasonService.list(null)).thenReturn(List.of());

        mvc.perform(get("/api/admin/stocktake-reasons"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        verify(reasonService).list(null);
    }

    @Test
    void createPassesRequestBody() throws Exception {
        when(reasonService.create(any())).thenReturn(view());

        mvc.perform(post("/api/admin/stocktake-reasons")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"lost\",\"name\":\"丢失/短少\",\"direction\":2,\"sortNo\":20}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("LOST"));

        ArgumentCaptor<com.yichen.mall.product.dto.StocktakeRequests.ReasonSave> captor =
                ArgumentCaptor.forClass(com.yichen.mall.product.dto.StocktakeRequests.ReasonSave.class);
        verify(reasonService).create(captor.capture());
        assertEquals("lost", captor.getValue().code());
        assertEquals(2, captor.getValue().direction());
        assertEquals(20, captor.getValue().sortNo());
    }

    @Test
    void createRejectsDirectionOutOfRange() throws Exception {
        mvc.perform(post("/api/admin/stocktake-reasons")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"LOST\",\"name\":\"丢失/短少\",\"direction\":4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void createRejectsLongName() throws Exception {
        mvc.perform(post("/api/admin/stocktake-reasons")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"LOST\",\"name\":\"" + "名".repeat(17) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void createRejectsBadSortNo() throws Exception {
        mvc.perform(post("/api/admin/stocktake-reasons")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"LOST\",\"name\":\"丢失/短少\",\"sortNo\":10000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void updateWrapsBizException() throws Exception {
        when(reasonService.update(eq(9L), any()))
                .thenThrow(new BizException("差异原因不存在，请刷新后重试"));

        mvc.perform(put("/api/admin/stocktake-reasons/9")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"丢失/短少\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1000))
                .andExpect(jsonPath("$.msg").value("差异原因不存在，请刷新后重试"));
    }

    @Test
    void updateStatusPassesEnabled() throws Exception {
        mvc.perform(put("/api/admin/stocktake-reasons/2/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":0}"))
                .andExpect(status().isOk());

        verify(reasonService).updateStatus(2L, 0);
    }

    @Test
    void updateStatusRejectsMissingEnabled() throws Exception {
        mvc.perform(put("/api/admin/stocktake-reasons/2/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    private StocktakeViews.ReasonView view() {
        return new StocktakeViews.ReasonView(2L, "LOST", "丢失/短少", 2, "盘亏", 20, 1, null, null);
    }
}
