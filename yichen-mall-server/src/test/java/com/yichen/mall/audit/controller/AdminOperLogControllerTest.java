package com.yichen.mall.audit.controller;

import com.yichen.mall.audit.dto.OperLogViews;
import com.yichen.mall.audit.service.OperLogQueryService;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 审计端点 payload（M89）：四个入口只做参数透传与包装，口径全在 service。
 *
 * <p>导出是唯一不走 {@code R<T>} 的入口，所以顺手钉住 CSV 响应头与附件名。
 */
class AdminOperLogControllerTest {

    private OperLogQueryService queryService;
    private AdminOperLogController controller;

    @BeforeEach
    void setUp() {
        queryService = mock(OperLogQueryService.class);
        controller = new AdminOperLogController(queryService);
    }

    @Test
    void pagePassesFiltersThrough() {
        PageResult<OperLogViews.ListView> page = PageResult.of(1L, List.of());
        when(queryService.page(any())).thenReturn(page);

        R<PageResult<OperLogViews.ListView>> response = controller.page(
                "stock", "stock.adjust", "admin", "sku", "SP001-0001", "成本价", 0, 30, 2, 50);

        ArgumentCaptor<OperLogViews.Query> captor = ArgumentCaptor.forClass(OperLogViews.Query.class);
        verify(queryService).page(captor.capture());
        OperLogViews.Query query = captor.getValue();
        assertEquals("stock", query.module());
        assertEquals("stock.adjust", query.action());
        assertEquals("admin", query.operator());
        assertEquals("sku", query.targetType());
        assertEquals("SP001-0001", query.targetNo());
        assertEquals("成本价", query.keyword());
        assertEquals(0, query.status());
        assertEquals(30, query.days());
        assertEquals(2, query.pageNo());
        assertEquals(50, query.pageSize());
        assertEquals(0, response.getCode());
        assertSame(page, response.getData());
    }

    @Test
    void summaryWrapsServiceView() {
        OperLogViews.SummaryView view = new OperLogViews.SummaryView(7, 0, 0, 0, 0, List.of(), List.of(),
                LocalDateTime.now());
        when(queryService.summary(7)).thenReturn(view);

        R<OperLogViews.SummaryView> response = controller.summary(7);

        assertEquals(0, response.getCode());
        assertSame(view, response.getData());
    }

    @Test
    void actionsWrapsServiceList() {
        List<OperLogViews.ActionView> actions = List.of(
                new OperLogViews.ActionView("stock", "库存", "stock.adjust", "调库存", "sku", 3));
        when(queryService.actions(30)).thenReturn(actions);

        R<List<OperLogViews.ActionView>> response = controller.actions(30);

        assertEquals(1, response.getData().size());
        assertEquals("调库存", response.getData().get(0).actionName());
    }

    @Test
    void exportReturnsCsvAttachment() {
        byte[] body = "\uFEFF\"createdAt\"\n".getBytes(StandardCharsets.UTF_8);
        when(queryService.export(any())).thenReturn(body);

        ResponseEntity<byte[]> response = controller.export("stock", "stock.adjust", "admin", "sku",
                "SP001-0001", "成本价", 1, 7);

        assertArrayEquals(body, response.getBody());
        assertEquals(MediaType.parseMediaType("text/csv;charset=UTF-8"), response.getHeaders().getContentType());
        String disposition = String.valueOf(response.getHeaders().getContentDisposition());
        assertTrue(disposition.contains("oper-logs-"));
        assertTrue(disposition.contains(".csv"));
        ArgumentCaptor<OperLogViews.Query> captor = ArgumentCaptor.forClass(OperLogViews.Query.class);
        verify(queryService).export(captor.capture());
        assertEquals(7, captor.getValue().days());
    }
}
