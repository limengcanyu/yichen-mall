package com.yichen.mall.product.controller;

import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.product.dto.StocktakeGapViews;
import com.yichen.mall.product.dto.StocktakeRequests;
import com.yichen.mall.product.dto.StocktakeTrendViews;
import com.yichen.mall.product.dto.StocktakeViews;
import com.yichen.mall.product.service.StocktakeGapService;
import com.yichen.mall.product.service.StocktakeService;
import com.yichen.mall.product.service.StocktakeTrendService;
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
    private StocktakeTrendService stocktakeTrendService;
    private StocktakeGapService stocktakeGapService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        stocktakeService = mock(StocktakeService.class);
        stocktakeTrendService = mock(StocktakeTrendService.class);
        stocktakeGapService = mock(StocktakeGapService.class);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders
                .standaloneSetup(new StocktakeController(stocktakeService, stocktakeTrendService,
                        stocktakeGapService))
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
    void gapsReturnsRows() throws Exception {
        when(stocktakeGapService.gaps(1L)).thenReturn(new StocktakeGapViews.GapView(1L,
                "PC20261226000001", "12 月全量盘点", 3, "已完成", LocalDateTime.now(),
                LocalDateTime.now(), List.of(new StocktakeGapViews.GapRow(11L, 1000L, "SP000100-1000",
                "9 号电池", "星辰电池", 50, 50, 0, 45, List.of(new StocktakeGapViews.GapBucket(
                2, "支付扣减", 3L, -5L)), -5L, 0L, 0L)), false));

        mvc.perform(get("/api/admin/stocktakes/1/gaps"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].sumChange").value(-5))
                .andExpect(jsonPath("$.data.rows[0].unexplainedQty").value(0))
                .andExpect(jsonPath("$.data.rows[0].buckets[0].label").value("支付扣减"));
    }

    @Test
    void gapLogsPassesLimitAndFallsBackOnNonNumeric() throws Exception {
        when(stocktakeGapService.logs(1L, 11L, 50)).thenReturn(new StocktakeGapViews.LogView(11L,
                1000L, "SP000100-1000", "9 号电池", LocalDateTime.now(), LocalDateTime.now(),
                List.of(new StocktakeGapViews.LogRow(1L, 2, "支付扣减", -1, -1, 45, 0, "YC1",
                        "system", null, LocalDateTime.now())), false));
        when(stocktakeGapService.logs(1L, 11L, null)).thenReturn(new StocktakeGapViews.LogView(11L,
                1000L, "SP000100-1000", "9 号电池", LocalDateTime.now(), LocalDateTime.now(),
                List.of(), true));

        mvc.perform(get("/api/admin/stocktakes/1/gaps/11/logs").param("limit", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].changeTypeLabel").value("支付扣减"));
        mvc.perform(get("/api/admin/stocktakes/1/gaps/11/logs").param("limit", "abc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.truncated").value(true));

        verify(stocktakeGapService).logs(1L, 11L, null);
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

    @Test
    void trendPassesMonths() throws Exception {
        when(stocktakeTrendService.trend(12)).thenReturn(new StocktakeTrendViews.TrendView(
                12, "2026-01-01", "2027-01-01", List.of(new StocktakeTrendViews.Point(
                "2026-12", "12月", 2, 37, 40, 5, 9L, 14L, -5L))));

        mvc.perform(get("/api/admin/stocktakes/trend").param("months", "12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.months").value(12))
                .andExpect(jsonPath("$.data.points[0].netQty").value(-5))
                .andExpect(jsonPath("$.data.points[0].label").value("12月"));
    }

    @Test
    void trendFallsBackOnNonNumericMonths() throws Exception {
        when(stocktakeTrendService.trend(null)).thenReturn(new StocktakeTrendViews.TrendView(
                6, "2026-07-01", "2027-01-01", List.of()));

        mvc.perform(get("/api/admin/stocktakes/trend").param("months", "abc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.months").value(6));

        when(stocktakeTrendService.skuRanking(null, null, null))
                .thenReturn(new StocktakeTrendViews.RankingView(6, "loss", 10, List.of()));
        mvc.perform(get("/api/admin/stocktakes/sku-ranking").param("limit", "abc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.limit").value(10));
    }

    @Test
    void skuRankingPassesFilters() throws Exception {
        when(stocktakeTrendService.skuRanking(6, "gain", 5)).thenReturn(new StocktakeTrendViews.RankingView(
                6, "gain", 5, List.of(new StocktakeTrendViews.Ranking(
                1000L, "SP000100-1000", "星辰 X1", "星辰 X1", 3, 11L, 0L, 11L, 2, null))));

        mvc.perform(get("/api/admin/stocktakes/sku-ranking")
                        .param("months", "6").param("direction", "gain").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.direction").value("gain"))
                .andExpect(jsonPath("$.data.items[0].netQty").value(11));
    }

    @Test
    void skuHistoryRequiresSkuId() throws Exception {
        when(stocktakeTrendService.skuHistory(null, null))
                .thenThrow(new com.yichen.mall.common.exception.BizException("请指定 SKU"));

        mvc.perform(get("/api/admin/stocktakes/sku-history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1000))
                .andExpect(jsonPath("$.msg").value("请指定 SKU"));
    }

    @Test
    void saveReasonsPassesBatchAndReturnsDetail() throws Exception {
        when(stocktakeService.saveReasons(eq(1L), any())).thenReturn(detail(3));

        mvc.perform(put("/api/admin/stocktakes/1/reasons")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"itemId\":101,\"reasonCode\":\"LOST\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(3));

        ArgumentCaptor<StocktakeRequests.ReasonBatch> captor =
                ArgumentCaptor.forClass(StocktakeRequests.ReasonBatch.class);
        verify(stocktakeService).saveReasons(eq(1L), captor.capture());
        assertEquals(101L, captor.getValue().items().get(0).itemId());
        assertEquals("LOST", captor.getValue().items().get(0).reasonCode());
    }

    @Test
    void saveReasonsRejectsEmptyItems() throws Exception {
        mvc.perform(put("/api/admin/stocktakes/1/reasons")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void saveReasonsRejectsLongReasonCode() throws Exception {
        mvc.perform(put("/api/admin/stocktakes/1/reasons")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"itemId\":101,\"reasonCode\":\"" + "A".repeat(33) + "\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void reasonSummaryFallsBackOnNonNumericMonths() throws Exception {
        when(stocktakeService.reasonSummary(null, "loss")).thenReturn(new StocktakeViews.ReasonSummaryView(
                6, "loss", "2026-07-01", "2027-01-01", 0, 0, List.of(),
                new StocktakeViews.Unclassified(0, 0)));

        mvc.perform(get("/api/admin/stocktakes/reasons")
                        .param("months", "abc").param("direction", "loss"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.months").value(6))
                .andExpect(jsonPath("$.data.unclassified.lines").value(0));

        verify(stocktakeService).reasonSummary(null, "loss");
    }

    private StocktakeViews.Detail detail(int status) {
        return new StocktakeViews.Detail(1L, "PC20261226000001", "12 月全仓盘点", 1, "全量",
                "全部启用 SKU", status, StocktakeViews.labelOf(status), 2, 0, 0, 0, 0,
                "admin", null, null, LocalDateTime.now(), null, null, null, null, List.of());
    }
}
