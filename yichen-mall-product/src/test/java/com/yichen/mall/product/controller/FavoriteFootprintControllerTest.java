package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.product.service.FavoriteService;
import com.yichen.mall.product.service.FootprintService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 收藏与足迹：七个端点都要求会员身份，userId 一律取当前登录会话而非入参。
 */
class FavoriteFootprintControllerTest {

    private static final long MEMBER_ID = 66L;

    private FavoriteService favoriteService;
    private FootprintService footprintService;
    private MockMvc favoriteMvc;
    private MockMvc footprintMvc;

    @BeforeEach
    void setUp() {
        favoriteService = mock(FavoriteService.class);
        footprintService = mock(FootprintService.class);
        favoriteMvc = MockMvcBuilders.standaloneSetup(new FavoriteController(favoriteService))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        footprintMvc = MockMvcBuilders.standaloneSetup(new FootprintController(footprintService))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
    }

    private static void loginAs(String role) {
        LoginContext.set(new LoginContext.LoginUser(MEMBER_ID, "13800138000", role));
    }

    @Test
    void favoriteAddUsesSessionUser() throws Exception {
        loginAs("MEMBER");
        when(favoriteService.add(MEMBER_ID, 100L)).thenReturn(Map.of("spuId", 100, "favorited", true));

        favoriteMvc.perform(post("/api/favorites/100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.favorited").value(true));

        verify(favoriteService).add(MEMBER_ID, 100L);
    }

    @Test
    void favoriteCancelAndStatus() throws Exception {
        loginAs("MEMBER");
        when(favoriteService.cancel(MEMBER_ID, 100L)).thenReturn(Map.of("favorited", false));
        when(favoriteService.status(MEMBER_ID, 100L)).thenReturn(Map.of("favorited", true));

        favoriteMvc.perform(delete("/api/favorites/100"))
                .andExpect(jsonPath("$.data.favorited").value(false));
        favoriteMvc.perform(get("/api/favorites/status").param("spuId", "100"))
                .andExpect(jsonPath("$.data.favorited").value(true));
    }

    @Test
    void favoritePagePassesPaging() throws Exception {
        loginAs("MEMBER");
        when(favoriteService.page(MEMBER_ID, 2L, 10L)).thenReturn(PageResult.of(1L, List.of()));

        favoriteMvc.perform(get("/api/favorites").param("pageNo", "2").param("pageSize", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));

        verify(favoriteService).page(MEMBER_ID, 2L, 10L);
    }

    @Test
    void favoriteRejectsGuest() throws Exception {
        loginAs("GUEST");

        favoriteMvc.perform(post("/api/favorites/100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1000));

        verify(favoriteService, never()).add(anyLong(), anyLong());
    }

    @Test
    void favoriteRejectsAnonymous() throws Exception {
        favoriteMvc.perform(get("/api/favorites/status").param("spuId", "100"))
                .andExpect(jsonPath("$.code").value(1000));

        verify(favoriteService, never()).status(anyLong(), anyLong());
    }

    @Test
    void footprintRecordPageClear() throws Exception {
        loginAs("MEMBER");
        when(footprintService.record(MEMBER_ID, 100L)).thenReturn(Map.of("recorded", true));
        when(footprintService.page(MEMBER_ID, 1L, 20L)).thenReturn(PageResult.of(0L, List.of()));
        when(footprintService.clear(MEMBER_ID)).thenReturn(Map.of("cleared", 3));

        footprintMvc.perform(post("/api/footprints/100"))
                .andExpect(jsonPath("$.data.recorded").value(true));
        footprintMvc.perform(get("/api/footprints"))
                .andExpect(jsonPath("$.data.total").value(0));
        footprintMvc.perform(delete("/api/footprints"))
                .andExpect(jsonPath("$.data.cleared").value(3));
    }

    @Test
    void footprintRejectsGuest() throws Exception {
        loginAs("GUEST");

        footprintMvc.perform(delete("/api/footprints"))
                .andExpect(jsonPath("$.code").value(1000));

        verify(footprintService, never()).clear(anyLong());
    }
}
