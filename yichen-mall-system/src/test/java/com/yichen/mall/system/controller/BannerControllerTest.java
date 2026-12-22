package com.yichen.mall.system.controller;

import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.system.dto.BannerSaveRequest;
import com.yichen.mall.system.service.BannerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端运营位：四个端点透传、标题校验、id 走路径参数。
 */
class BannerControllerTest {

    private static final String BODY = "{\"title\":\"易用的电商底座\",\"subtitle\":\"简易 · 变易 · 不易\","
            + "\"linkType\":\"NONE\"}";

    private BannerService bannerService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        bannerService = mock(BannerService.class);
        mvc = MockMvcBuilders.standaloneSetup(new BannerController(bannerService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void listIncludesOfflineItems() throws Exception {
        when(bannerService.listAll()).thenReturn(List.of(
                Map.of("id", 1, "title", "上新", "status", 1),
                Map.of("id", 2, "title", "下架", "status", 0)));

        mvc.perform(get("/api/admin/banners"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[1].status").value(0));
    }

    @Test
    void createReturnsNewId() throws Exception {
        when(bannerService.create(any())).thenReturn(9L);

        mvc.perform(post("/api/admin/banners")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(9));

        verify(bannerService).create(any(BannerSaveRequest.class));
    }

    @Test
    void createRejectsBlankTitle() throws Exception {
        mvc.perform(post("/api/admin/banners")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(bannerService, never()).create(any());
    }

    @Test
    void updatePassesPathVariable() throws Exception {
        mvc.perform(put("/api/admin/banners/3")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(bannerService).update(eq(3L), any(BannerSaveRequest.class));
    }

    @Test
    void deletePassesPathVariable() throws Exception {
        mvc.perform(delete("/api/admin/banners/3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(bannerService).delete(3L);
    }
}
