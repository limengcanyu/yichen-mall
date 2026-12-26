package com.yichen.mall.product.controller;

import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.product.dto.StocktakeRequests;
import com.yichen.mall.product.dto.StocktakeViews;
import com.yichen.mall.product.service.StocktakeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.time.LocalDateTime;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 库存盘点单入口（M62）：参数绑定 + DTO 校验 + 下传 service + R 包装 + CSV 附件头。
 *
 * <p>业务规则（范围生成、缺盘拒绝、按差异调整、盘亏不足整单回滚）在
 * {@code StocktakeServiceTest} 覆盖。
 */
class StocktakeControllerTest {

    private StocktakeService stocktakeService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        stocktakeService = mock(StocktakeService.class);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(new StocktakeController(stocktakeService))
                .setValidator(validator)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void pagePassesFilters() throws Exception {
        when(stocktakeService.page(1, "12 月", 2, 20)).thenReturn(PageResult.of(0L, List.of()));

        mvc.perform(get("/api/admin/stocktakes")
                        .param("status", "1").param("keyword", "12 月")
                        .param("pageNo", "2").param("pageSize", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void pageDefaults() throws Exception {
        when(stocktakeService.page(null, null, 1, 10)).thenReturn(PageResult.of(0L, List.of()));

        mvc.perform(get("/api/admin/stocktakes"))
                .andExpect(status().isOk());
    }

    @Test
    void summaryReturnsKpi() throws Exception {
        when(stocktakeService.summary()).thenReturn(new StocktakeViews.Summary(2, 1, 3, 12, 5));

        mvc.perform(get("/api/admin/stocktakes/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.counting").value(2))
                .andExpect(jsonPath("$.data.monthLossQty").value(5));
    }

    @Test
    void createPassesRequestAndOperator() throws Exception {
        when(stocktakeService.create(any(), eq("system")))
                .thenReturn(new StocktakeViews.CreateResult(1L, "PC20261226000001", 25, 1, "盘点中"));

        mvc.perform(post("/api/admin/stocktakes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"12 月全仓盘点\",\"scope\":2,\"categoryId\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.itemCount").value(25));

        ArgumentCaptor<StocktakeRequests.Create> captor =
                ArgumentCaptor.forClass(StocktakeRequests.Create.class);
        verify(stocktakeService).create(captor.capture(), eq("system"));
        assertEquals("12 月全仓盘点", captor.getValue().name());
        assertEquals(2, captor.getValue().scope());
        assertEquals(3L, captor.getValue().categoryId());
    }

    @Test
    void createRejectsTooLongName() throws Exception {
        mvc.perform(post("/api/admin/stocktakes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + "盘".repeat(65) + "\",\"scope\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void saveCountsRejectsEmptyItems() throws Exception {
        mvc.perform(put("/api/admin/stocktakes/1/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void saveCountsRejectsNegativeCount() throws Exception {
        mvc.perform(put("/api/admin/stocktakes/1/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"itemId\":1,\"countedQty\":-1}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void saveCountsPassesRows() throws Exception {
        when(stocktakeService.saveCounts(eq(1L), any(), eq("system"))).thenReturn(detail(1));

        mvc.perform(put("/api/admin/stocktakes/1/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"itemId\":11,\"countedQty\":8,\"reason\":\"破损\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(1));
    }

    @Test
    void submitConfirmCancelReturnDetail() throws Exception {
        when(stocktakeService.submit(eq(1L), eq("system"))).thenReturn(detail(2));
        when(stocktakeService.confirm(eq(1L), eq("system"))).thenReturn(detail(3));
        when(stocktakeService.cancel(eq(1L), eq("system"))).thenReturn(detail(4));

        mvc.perform(post("/api/admin/stocktakes/1/submit"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.statusLabel").value("待审核"));
        mvc.perform(post("/api/admin/stocktakes/1/confirm"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.statusLabel").value("已完成"));
        mvc.perform(post("/api/admin/stocktakes/1/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.statusLabel").value("已取消"));
    }

    @Test
    void exportReturnsCsvAttachment() throws Exception {
        when(stocktakeService.exportCsv(1L)).thenReturn("a,b\n".getBytes());
        when(stocktakeService.exportFileName(1L)).thenReturn("stocktake-PC1-20261226-1200.csv");

        mvc.perform(get("/api/admin/stocktakes/1/export"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("text/csv")))
                .andExpect(header().string("Content-Disposition",
                        containsString("stocktake-PC1-20261226-1200.csv")));
    }

    private StocktakeViews.Detail detail(int status) {
        return new StocktakeViews.Detail(1L, "PC20261226000001", "12 月全仓盘点", 1, "全量",
                "全部启用 SKU", status, StocktakeViews.labelOf(status), 2, 0, 0, 0, 0,
                "admin", null, null, LocalDateTime.now(), null, null, null, null, List.of());
    }
}
