package com.yichen.mall.member.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.trade.service.PointService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 我的积分：薄壳只做「读当前登录人」，余额、等级与明细全部来自交易域。
 */
class MemberPointsControllerTest {

    private PointService pointService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        pointService = mock(PointService.class);
        mvc = MockMvcBuilders.standaloneSetup(new MemberPointsController(pointService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        LoginContext.set(new LoginContext.LoginUser(5L, "13800138000", "MEMBER"));
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
    }

    @Test
    void viewReadsCurrentMember() throws Exception {
        when(pointService.view(5L)).thenReturn(Map.of("points", 120, "available", 100, "levelName", "白银会员"));

        mvc.perform(get("/api/member/points"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.points").value(120))
                .andExpect(jsonPath("$.data.levelName").value("白银会员"));
    }

    @Test
    void logsUsePagingDefaultsAndOptionalType() throws Exception {
        when(pointService.logs(eq(5L), eq(1L), eq(20L), isNull()))
                .thenReturn(PageResult.of(0, List.of()));

        mvc.perform(get("/api/member/points/logs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));

        verify(pointService).logs(5L, 1L, 20L, null);
    }

    @Test
    void logsPassTypeThrough() throws Exception {
        when(pointService.logs(eq(5L), eq(2L), eq(10L), eq(2)))
                .thenReturn(PageResult.of(1, List.of(Map.of("points", 10))));

        mvc.perform(get("/api/member/points/logs")
                        .param("page", "2").param("size", "10").param("type", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records[0].points").value(10));

        verify(pointService).logs(5L, 2L, 10L, 2);
    }

    @Test
    void logsWithoutTypePassesNull() throws Exception {
        when(pointService.logs(eq(5L), eq(1L), eq(50L), isNull()))
                .thenReturn(PageResult.of(0, List.of()));

        mvc.perform(get("/api/member/points/logs").param("size", "50"))
                .andExpect(status().isOk());

        verify(pointService).logs(5L, 1L, 50L, null);
    }
}
