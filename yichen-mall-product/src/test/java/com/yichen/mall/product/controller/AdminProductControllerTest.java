package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.product.dto.CategoryTreeNode;
import com.yichen.mall.product.dto.SkuStockRequest;
import com.yichen.mall.product.dto.SpuCreateRequest;
import com.yichen.mall.product.service.CategoryService;
import com.yichen.mall.product.service.SkuPriceImportService;
import com.yichen.mall.product.service.SkuCostService;
import com.yichen.mall.product.service.SkuPriceService;
import com.yichen.mall.product.service.SkuQueryService;
import com.yichen.mall.product.service.SkuStockImportService;
import com.yichen.mall.product.service.SkuStockService;
import com.yichen.mall.product.service.SpuImportService;
import com.yichen.mall.product.service.SpuService;
import com.yichen.mall.product.service.StockLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端商品域五个入口：SPU 增改查与上下架、分类增改删与树、库存调整、库存流水。
 *
 * <p>只验证「参数绑定 + 校验 + 下传 service + R 包装」，业务规则在 service 单测覆盖。
 */
class AdminProductControllerTest {

    private SpuService spuService;
    private SpuImportService spuImportService;
    private SkuStockImportService skuStockImportService;
    private SkuPriceService skuPriceService;
    private SkuPriceImportService skuPriceImportService;
    private SkuCostService skuCostService;
    private CategoryService categoryService;
    private SkuStockService skuStockService;
    private StockLogService stockLogService;

    private MockMvc spuMvc;
    private MockMvc categoryMvc;
    private MockMvc skuMvc;
    private SkuQueryService skuQueryService;
    private MockMvc stockLogMvc;

    @BeforeEach
    void setUp() {
        spuService = mock(SpuService.class);
        spuImportService = mock(SpuImportService.class);
        skuStockImportService = mock(SkuStockImportService.class);
        skuPriceService = mock(SkuPriceService.class);
        skuPriceImportService = mock(SkuPriceImportService.class);
        skuCostService = mock(SkuCostService.class);
        skuQueryService = mock(SkuQueryService.class);
        categoryService = mock(CategoryService.class);
        skuStockService = mock(SkuStockService.class);
        stockLogService = mock(StockLogService.class);
        spuMvc = MockMvcBuilders.standaloneSetup(new SpuController(spuService, spuImportService))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        categoryMvc = MockMvcBuilders.standaloneSetup(new CategoryController(categoryService))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        skuMvc = MockMvcBuilders.standaloneSetup(
                        new SkuController(skuStockService, skuStockImportService, skuPriceService,
                                skuPriceImportService, skuCostService, skuQueryService))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        stockLogMvc = MockMvcBuilders.standaloneSetup(new StockLogController(stockLogService))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private static final String SPU_BODY = "{\"name\":\"茶杯\",\"categoryId\":1,"
            + "\"skus\":[{\"name\":\"白瓷\",\"price\":19.90,\"stock\":10}]}";

    // ---------- SPU ----------

    @Test
    void createSpuBindsNestedSkus() throws Exception {
        when(spuService.create(any())).thenReturn(100L);

        spuMvc.perform(post("/api/admin/spus")
                        .contentType(MediaType.APPLICATION_JSON).content(SPU_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(100));

        ArgumentCaptor<SpuCreateRequest> captor = ArgumentCaptor.forClass(SpuCreateRequest.class);
        verify(spuService).create(captor.capture());
        assertEquals("茶杯", captor.getValue().getName());
        assertEquals(1, captor.getValue().getSkus().size());
    }

    @Test
    void createSpuRejectsBlankNameBeforeService() throws Exception {
        spuMvc.perform(post("/api/admin/spus")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"categoryId\":1,\"skus\":[{\"name\":\"白瓷\",\"price\":1,\"stock\":0}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(spuService, never()).create(any());
    }

    @Test
    void pagePassesFilters() throws Exception {
        when(spuService.page(2L, 5L, 3L, "杯", null)).thenReturn(PageResult.of(0L, List.of()));

        spuMvc.perform(get("/api/admin/spus")
                        .param("pageNo", "2").param("pageSize", "5")
                        .param("categoryId", "3").param("name", "杯"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void detailAndUpdateAndStatus() throws Exception {
        when(spuService.detail(100L)).thenReturn(Map.of("id", 100));

        spuMvc.perform(get("/api/admin/spus/100"))
                .andExpect(jsonPath("$.data.id").value(100));

        spuMvc.perform(put("/api/admin/spus/100")
                        .contentType(MediaType.APPLICATION_JSON).content(SPU_BODY))
                .andExpect(jsonPath("$.code").value(0));
        verify(spuService).update(eq(100L), any());

        spuMvc.perform(put("/api/admin/spus/100/status")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":0}"))
                .andExpect(jsonPath("$.code").value(0));
        verify(spuService).updateStatus(100L, 0);
    }

    @Test
    void statusRejectsMissingStatus() throws Exception {
        spuMvc.perform(put("/api/admin/spus/100/status")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(jsonPath("$.code").value(400));

        verify(spuService, never()).updateStatus(any(), any(Integer.class));
    }

    @Test
    void serviceBizErrorBecomesCodeInBody() throws Exception {
        when(spuService.detail(404L)).thenThrow(new BizException("商品不存在"));

        spuMvc.perform(get("/api/admin/spus/404"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1000))
                .andExpect(jsonPath("$.msg").isNotEmpty());
    }

    // ---------- 分类 ----------

    @Test
    void categoryCreateUpdateDeleteTree() throws Exception {
        when(categoryService.create(any())).thenReturn(7L);

        categoryMvc.perform(post("/api/admin/categories")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"茶具\"}"))
                .andExpect(jsonPath("$.data").value(7));

        categoryMvc.perform(put("/api/admin/categories")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":7,\"name\":\"茶具\",\"parentId\":0,\"sort\":1}"))
                .andExpect(jsonPath("$.code").value(0));
        verify(categoryService).update(any());

        categoryMvc.perform(delete("/api/admin/categories/7"))
                .andExpect(jsonPath("$.code").value(0));
        verify(categoryService).delete(7L);

        CategoryTreeNode node = new CategoryTreeNode();
        node.setId(1L);
        when(categoryService.tree()).thenReturn(List.of(node));
        categoryMvc.perform(get("/api/admin/categories/tree"))
                .andExpect(jsonPath("$.data[0].id").value(1));
    }

    @Test
    void categoryCreateRejectsBlankName() throws Exception {
        categoryMvc.perform(post("/api/admin/categories")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"  \"}"))
                .andExpect(jsonPath("$.code").value(400));

        verify(categoryService, never()).create(any());
    }

    @Test
    void categoryDeleteSurfacesChildGuard() throws Exception {
        doThrow(new BizException("请先删除子分类")).when(categoryService).delete(9L);

        categoryMvc.perform(delete("/api/admin/categories/9"))
                .andExpect(jsonPath("$.code").value(1000))
                .andExpect(jsonPath("$.msg").isNotEmpty());
    }

    // ---------- SKU 库存 ----------

    @Test
    void adjustStockBindsModeAndValue() throws Exception {
        when(skuStockService.adjust(eq(5L), any())).thenReturn(Map.of("stock", 30, "lockedStock", 2));

        skuMvc.perform(put("/api/admin/skus/5/stock")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"SET\",\"value\":30}"))
                .andExpect(jsonPath("$.data.stock").value(30));

        ArgumentCaptor<SkuStockRequest> captor = ArgumentCaptor.forClass(SkuStockRequest.class);
        verify(skuStockService).adjust(eq(5L), captor.capture());
        assertEquals("SET", captor.getValue().getMode());
        assertEquals(30, captor.getValue().getValue());
    }

    @Test
    void adjustStockRejectsIllegalMode() throws Exception {
        skuMvc.perform(put("/api/admin/skus/5/stock")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"ADD\",\"value\":1}"))
                .andExpect(jsonPath("$.code").value(400));

        verify(skuStockService, never()).adjust(any(), any());
    }

    // ---------- SKU 改价（M50） ----------

    @Test
    void changePriceBindsPriceAndReturnsBothSides() throws Exception {
        when(skuPriceService.change(eq(5L), any())).thenReturn(new SkuPriceService.PriceChange(
                5L, "SP000100-1000", "曜石黑", new BigDecimal("2199.00"), new BigDecimal("1999.00")));

        skuMvc.perform(put("/api/admin/skus/5/price")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"price\":1999.00}"))
                .andExpect(jsonPath("$.data.priceBefore").value(2199.00))
                .andExpect(jsonPath("$.data.priceAfter").value(1999.00));

        verify(skuPriceService).change(eq(5L), eq(new BigDecimal("1999.00")));
    }

    @Test
    void changePriceRejectsZeroBeforeService() throws Exception {
        skuMvc.perform(put("/api/admin/skus/5/price")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"price\":0}"))
                .andExpect(jsonPath("$.code").value(400));

        verify(skuPriceService, never()).change(any(), any());
    }

    @Test
    void priceTemplateIsCsvAttachment() throws Exception {
        when(skuPriceImportService.templateCsv()).thenReturn("skuNo,price\n".getBytes());

        skuMvc.perform(get("/api/admin/skus/price/import-template"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("text/csv")));
    }

    // ---------- 库存流水 ----------

    @Test
    void stockLogPagePassesFilters() throws Exception {
        when(stockLogService.page(5L, "O1", 3, 1L, 20L)).thenReturn(PageResult.of(0L, List.of()));

        stockLogMvc.perform(get("/api/admin/stock-logs")
                        .param("skuId", "5").param("orderNo", "O1").param("changeType", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void stockLogPageDefaults() throws Exception {
        when(stockLogService.page(null, null, null, 1L, 20L)).thenReturn(PageResult.of(0L, List.of()));

        stockLogMvc.perform(get("/api/admin/stock-logs"))
                .andExpect(status().isOk());
    }

    // ---------- SKU 选项 ----------

    @Test
    void skuOptionsPassKeywordAndPaging() throws Exception {
        when(skuQueryService.options("星辰", 1L, 20L)).thenReturn(PageResult.of(0L, List.of()));

        skuMvc.perform(get("/api/admin/skus").param("keyword", "星辰"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void skuOptionsRejectTooLongKeyword() throws Exception {
        when(skuQueryService.options(any(), anyLong(), anyLong()))
                .thenThrow(new BizException("关键词最多 32 字"));

        skuMvc.perform(get("/api/admin/skus").param("keyword", "x".repeat(33)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1000))
                .andExpect(jsonPath("$.msg").value("关键词最多 32 字"));
    }
}
