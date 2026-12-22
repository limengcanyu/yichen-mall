package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.product.dto.CategoryTreeNode;
import com.yichen.mall.product.service.CategoryService;
import com.yichen.mall.product.service.SpuService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 买家目录三个只读端点：分类树只出启用项，列表 7 个筛选参数原样下传，详情按 id 查。
 */
class MallCatalogControllerTest {

    private CategoryService categoryService;
    private SpuService spuService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        categoryService = mock(CategoryService.class);
        spuService = mock(SpuService.class);
        mvc = MockMvcBuilders
                .standaloneSetup(new MallCatalogController(categoryService, spuService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void categoriesComeFromMallTree() throws Exception {
        CategoryTreeNode node = new CategoryTreeNode();
        node.setId(1L);
        node.setName("茶具");
        when(categoryService.mallTree()).thenReturn(List.of(node));

        mvc.perform(get("/api/mall/categories"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("茶具"));
    }

    @Test
    void spusPassAllFiltersThrough() throws Exception {
        when(spuService.mallPage(1L, 20L, 3L, "杯", null, null, "priceAsc"))
                .thenReturn(PageResult.of(0L, List.of()));

        mvc.perform(get("/api/mall/spus")
                        .param("categoryId", "3")
                        .param("keyword", "杯")
                        .param("sort", "priceAsc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));

        verify(spuService).mallPage(1L, 20L, 3L, "杯", null, null, "priceAsc");
    }

    @Test
    void spusDefaultPagingAndBlankFilters() throws Exception {
        when(spuService.mallPage(1L, 20L, null, null, null, null, null))
                .thenReturn(PageResult.of(1L, List.of(Map.of("id", 100))));

        mvc.perform(get("/api/mall/spus"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records[0].id").value(100));

        verify(spuService).mallPage(1L, 20L, null, null, null, null, null);
    }

    @Test
    void detailGoesThroughMallDetail() throws Exception {
        when(spuService.mallDetail(100L)).thenReturn(Map.of("id", 100, "name", "茶杯"));

        mvc.perform(get("/api/mall/spus/100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("茶杯"));
    }

    @Test
    void priceRangeIsForwarded() throws Exception {
        BigDecimal min = new BigDecimal("10.00");
        BigDecimal max = new BigDecimal("99.00");
        when(spuService.mallPage(1L, 20L, null, null, min, max, null))
                .thenReturn(PageResult.of(0L, List.of()));

        mvc.perform(get("/api/mall/spus")
                        .param("minPrice", "10.00")
                        .param("maxPrice", "99.00"))
                .andExpect(status().isOk());

        verify(spuService).mallPage(1L, 20L, null, null, min, max, null);
    }
}
