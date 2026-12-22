package com.yichen.mall.system.controller;

import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.system.service.BannerService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 买家端运营位：公开读取只出上架项。
 */
class MallBannerControllerTest {

    @Test
    void listExposesPublicFieldsOnly() throws Exception {
        BannerService bannerService = mock(BannerService.class);
        when(bannerService.listPublic()).thenReturn(List.of(
                Map.of("id", 1, "title", "上新", "linkType", "PRODUCT")));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new MallBannerController(bannerService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/api/mall/banners"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data[0].title").value("上新"));
    }
}
