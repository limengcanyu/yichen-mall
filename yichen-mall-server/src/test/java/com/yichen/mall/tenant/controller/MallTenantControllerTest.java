package com.yichen.mall.tenant.controller;

import com.yichen.mall.framework.tenant.TenantDirectory;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 公开店铺信息：存在、停用、不存在三种结果。
 */
class MallTenantControllerTest {

    private TenantDirectory tenantDirectory;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        tenantDirectory = mock(TenantDirectory.class);
        mvc = MockMvcBuilders.standaloneSetup(new MallTenantController(tenantDirectory))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void returnsEnabledTenant() throws Exception {
        when(tenantDirectory.findByCode("plat"))
                .thenReturn(Optional.of(new TenantDirectory.TenantInfo(0L, "plat", "易宸商城", 1, null)));

        mvc.perform(get("/api/mall/tenant").param("code", "plat"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("plat"))
                .andExpect(jsonPath("$.data.name").value("易宸商城"));
    }

    @Test
    void rejectsDisabledTenant() throws Exception {
        when(tenantDirectory.findByCode("shop02"))
                .thenReturn(Optional.of(new TenantDirectory.TenantInfo(2L, "shop02", "二号店", 0, null)));

        mvc.perform(get("/api/mall/tenant").param("code", "shop02"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.msg").value("店铺不存在或已停用"));
    }

    @Test
    void listsOnlyEnabledShopsWithPlatformFirst() throws Exception {
        when(tenantDirectory.enabledShops()).thenReturn(List.of(
                new TenantDirectory.TenantInfo(0L, "plat", "易宸商城（平台自营）", 1, null),
                new TenantDirectory.TenantInfo(2L, "shop03", "三号店 · 生鲜", 1, null)));

        mvc.perform(get("/api/mall/tenants"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].code").value("plat"))
                .andExpect(jsonPath("$.data[0].platform").value(true))
                .andExpect(jsonPath("$.data[1].code").value("shop03"))
                .andExpect(jsonPath("$.data[1].name").value("三号店 · 生鲜"))
                .andExpect(jsonPath("$.data[1].platform").value(false));
    }

    @Test
    void rejectsUnknownTenant() throws Exception {
        when(tenantDirectory.findByCode("ghost")).thenReturn(Optional.empty());

        mvc.perform(get("/api/mall/tenant").param("code", "ghost"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(404));
    }
}
