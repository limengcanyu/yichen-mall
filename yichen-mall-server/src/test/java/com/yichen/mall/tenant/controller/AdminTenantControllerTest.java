package com.yichen.mall.tenant.controller;

import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.tenant.dto.TenantBootstrapResult;
import com.yichen.mall.tenant.dto.TenantView;
import com.yichen.mall.tenant.service.TenantBootstrapService;
import com.yichen.mall.tenant.service.TenantService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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
 * 管理端店铺接口：五个端点透传、路径参数、请求体校验。
 */
class AdminTenantControllerTest {

    private TenantService tenantService;
    private TenantBootstrapService bootstrapService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        tenantService = mock(TenantService.class);
        bootstrapService = mock(TenantBootstrapService.class);
        mvc = MockMvcBuilders.standaloneSetup(
                        new AdminTenantController(tenantService, bootstrapService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void listPassesFilters() throws Exception {
        when(tenantService.list("plat", 1, null)).thenReturn(List.of(view(0L, "plat", true)));

        mvc.perform(get("/api/admin/tenants").param("keyword", "plat").param("status", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].platform").value(true))
                .andExpect(jsonPath("$.data[0].code").value("plat"));

        verify(tenantService).list("plat", 1, null);
    }

    @Test
    void listPassesExpiringFlag() throws Exception {
        when(tenantService.list(null, null, true)).thenReturn(List.of());

        mvc.perform(get("/api/admin/tenants").param("expiring", "true"))
                .andExpect(status().isOk());

        verify(tenantService).list(null, null, true);
    }

    @Test
    void renewPassesDaysAndEnable() throws Exception {
        when(tenantService.renew(eq(2L), any())).thenReturn(view(2L, "shop02", true));

        mvc.perform(post("/api/admin/tenants/2/renew")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"days\":90,\"enable\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("shop02"));

        ArgumentCaptor<com.yichen.mall.tenant.dto.TenantRenewRequest> captor =
                ArgumentCaptor.forClass(com.yichen.mall.tenant.dto.TenantRenewRequest.class);
        verify(tenantService).renew(eq(2L), captor.capture());
        assertEquals(90, captor.getValue().getDays());
        assertTrue(captor.getValue().getEnable());
    }

    @Test
    void renewRejectsMissingDays() throws Exception {
        mvc.perform(post("/api/admin/tenants/2/renew")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"days\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(tenantService, never()).renew(any(), any());
    }

    @Test
    void createRejectsShortCode() throws Exception {
        mvc.perform(post("/api/admin/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"a\",\"name\":\"新店\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(tenantService, never()).create(any());
    }

    @Test
    void createReturnsSavedTenant() throws Exception {
        when(tenantService.create(any())).thenReturn(view(2L, "shop02", false));

        mvc.perform(post("/api/admin/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"shop02\",\"name\":\"二号店\","
                                + "\"contact\":\"张三\",\"phone\":\"13800001111\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(2))
                .andExpect(jsonPath("$.data.code").value("shop02"));
    }

    @Test
    void updateUsesPathId() throws Exception {
        when(tenantService.update(eq(2L), any())).thenReturn(view(2L, "shop02", true));

        mvc.perform(put("/api/admin/tenants/2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"二号店改名\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.initialized").value(true));

        verify(tenantService).update(eq(2L), any());
    }

    @Test
    void updateStatusReadsStatusFromBody() throws Exception {
        when(tenantService.updateStatus(2L, 0)).thenReturn(view(2L, "shop02", true));

        mvc.perform(put("/api/admin/tenants/2/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":0}"))
                .andExpect(status().isOk());

        verify(tenantService).updateStatus(2L, 0);
    }

    @Test
    void bootstrapReturnsCreatedAndSkipped() throws Exception {
        when(bootstrapService.bootstrap(2L)).thenReturn(new TenantBootstrapResult(2L,
                Map.of("categories", 3, "levels", 4), List.of("freightRule")));

        mvc.perform(post("/api/admin/tenants/2/bootstrap"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value(2))
                .andExpect(jsonPath("$.data.created.categories").value(3))
                .andExpect(jsonPath("$.data.skipped[0]").value("freightRule"));
    }

    private static TenantView view(Long id, String code, boolean initialized) {
        return TenantView.of(tenant(id, code), initialized, java.time.LocalDateTime.now(), 30);
    }

    private static com.yichen.mall.system.entity.SysTenant tenant(Long id, String code) {
        com.yichen.mall.system.entity.SysTenant tenant = new com.yichen.mall.system.entity.SysTenant();
        tenant.setId(id);
        tenant.setCode(code);
        tenant.setName(code);
        tenant.setStatus(1);
        return tenant;
    }
}
