package com.yichen.mall.tenant.controller;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantDirectory;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 公开店铺信息：可用、停用、到期、不存在四种结果。
 *
 * <p>「能不能用」统一由 {@link TenantDirectory#requireEnabled(String)} 判定（启用 + 未到期），
 * 控制器只做透传与字段裁剪，因此这里只校验它对三种不可用情形的统一口径。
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
        when(tenantDirectory.requireEnabled("plat"))
                .thenReturn(new TenantDirectory.TenantInfo(0L, "plat", "易宸商城", 1, null));

        mvc.perform(get("/api/mall/tenant").param("code", "plat"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("plat"))
                .andExpect(jsonPath("$.data.name").value("易宸商城"))
                .andExpect(jsonPath("$.data.platform").value(true))
                // 到期时间是运营字段，公开接口不下发
                .andExpect(jsonPath("$.data.expireAt").doesNotExist())
                .andExpect(jsonPath("$.data.status").doesNotExist());
    }

    @Test
    void rejectsDisabledTenant() throws Exception {
        when(tenantDirectory.requireEnabled("shop02"))
                .thenThrow(new BizException(ResultCode.PARAM_ERROR.getCode(), "店铺不存在或已停用"));

        mvc.perform(get("/api/mall/tenant").param("code", "shop02"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("店铺不存在或已停用"));
    }

    @Test
    void rejectsExpiredTenantSameAsDisabled() throws Exception {
        when(tenantDirectory.requireEnabled("shop04"))
                .thenThrow(new BizException(ResultCode.PARAM_ERROR.getCode(), "店铺不存在或已停用"));

        mvc.perform(get("/api/mall/tenant").param("code", "shop04"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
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
        when(tenantDirectory.requireEnabled("ghost"))
                .thenThrow(new BizException(ResultCode.PARAM_ERROR.getCode(), "店铺不存在或已停用"));

        mvc.perform(get("/api/mall/tenant").param("code", "ghost"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("店铺不存在或已停用"));
    }
}
