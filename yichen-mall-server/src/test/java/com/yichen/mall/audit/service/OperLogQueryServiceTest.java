package com.yichen.mall.audit.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.audit.dto.OperLogViews;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.audit.OperModules;
import com.yichen.mall.framework.audit.entity.OperLog;
import com.yichen.mall.framework.audit.mapper.OperLogMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 审计查询语义（M89）：列表映射与排序、概览聚合、动作清单排序、12 列导出与超行拒绝。
 *
 * <p>聚合刻意在 Java 里做，所以这里用真实行数据喂 {@code selectList} 即可断言全部数字，
 * 不需要为「按模块计数」再起一个 {@code @SpringBootTest}。
 */
class OperLogQueryServiceTest {

    private OperLogMapper operLogMapper;
    private OperLogQueryService service;

    @BeforeEach
    void setUp() {
        operLogMapper = mock(OperLogMapper.class);
        service = new OperLogQueryService(operLogMapper);
    }

    @Test
    void pageMapsRowAndDefaultsNulls() {
        OperLog row = row(OperModules.STOCK, "stock.adjust", "调库存", "admin", 1,
                LocalDateTime.now().minusMinutes(5));
        row.setCostMs(null);
        Page<OperLog> page = new Page<>(1, 20);
        page.setRecords(List.of(row));
        page.setTotal(1L);
        when(operLogMapper.selectPage(any(), any())).thenReturn(page);

        PageResult<OperLogViews.ListView> result = service.page(
                new OperLogViews.Query(null, null, null, null, null, null, null, 7, 1, 20));

        assertEquals(1L, result.getTotal().longValue());
        OperLogViews.ListView view = result.getRecords().get(0);
        assertEquals("库存", view.moduleName());
        assertEquals(0L, view.costMs());
        assertEquals("SP001-0001", view.targetNo());
        assertNull(view.errorMsg());
    }

    @Test
    void summaryAggregatesCountsAndRanks() {
        LocalDateTime today = LocalDate.now().atStartOfDay().plusHours(1);
        LocalDateTime before = LocalDateTime.now().minusDays(3);
        List<OperLog> rows = List.of(
                row(OperModules.STOCK, "stock.adjust", "调库存", "admin", 1, today),
                row(OperModules.STOCK, "stock.adjust", "调库存", "admin", 1, before),
                row(OperModules.STOCK, "stock.adjust", "调库存", "operator1", 0, before),
                row(OperModules.REFUND, "refund.reject", "拒绝售后", "admin", 1, before));
        when(operLogMapper.selectList(any())).thenReturn(rows);

        OperLogViews.SummaryView summary = service.summary(7);

        assertEquals(7, summary.days());
        assertEquals(4, summary.total());
        assertEquals(1, summary.failed());
        assertEquals(2, summary.operators());
        assertEquals(1, summary.todayTotal());
        assertEquals("库存", summary.byModule().get(0).moduleName());
        assertEquals(3, summary.byModule().get(0).count());
        assertEquals(1, summary.byModule().get(0).failed());
        assertEquals("售后", summary.byModule().get(1).moduleName());
        assertEquals("admin", summary.topOperators().get(0).operatorName());
        assertEquals(3, summary.topOperators().get(0).count());
    }

    @Test
    void summaryFallsBackToSevenDays() {
        when(operLogMapper.selectList(any())).thenReturn(List.of());

        OperLogViews.SummaryView summary = service.summary(5);

        assertEquals(7, summary.days());
        assertEquals(0, summary.total());
        assertTrue(summary.byModule().isEmpty());
        assertTrue(summary.topOperators().isEmpty());
    }

    @Test
    void actionsSortByModuleOrderThenCount() {
        List<OperLog> rows = List.of(
                row(OperModules.REFUND, "refund.reject", "拒绝售后", "admin", 1, LocalDateTime.now()),
                row(OperModules.STOCK, "stock.adjust", "调库存", "admin", 1, LocalDateTime.now()),
                row(OperModules.STOCK, "stock.import", "批量调库存", "admin", 1, LocalDateTime.now()),
                row(OperModules.STOCK, "stock.adjust", "调库存", "admin", 1, LocalDateTime.now()));
        when(operLogMapper.selectList(any())).thenReturn(rows);

        List<OperLogViews.ActionView> actions = service.actions(30);

        assertEquals(3, actions.size());
        // goods < stock < refund：库存两动作排在售后前，同模块内按次数降序
        assertEquals("stock.adjust", actions.get(0).action());
        assertEquals(2, actions.get(0).count());
        assertEquals("stock.import", actions.get(1).action());
        assertEquals("refund.reject", actions.get(2).action());
        assertEquals("stock", actions.get(0).module());
        assertEquals("库存", actions.get(0).moduleName());
    }

    @Test
    void exportWritesTwelveColumnsWithBom() {
        OperLog ok = row(OperModules.STOCK, "stock.adjust", "调库存", "admin", 1,
                LocalDateTime.of(2027, 1, 1, 9, 30, 15));
        ok.setHttpMethod("PUT");
        ok.setRequestUri("/api/admin/skus/9/stock");
        OperLog failed = row(OperModules.STOCK, "stock.adjust", "调库存", "admin", 0,
                LocalDateTime.of(2027, 1, 1, 9, 31, 0));
        failed.setErrorMsg("BizException: 库存不足");
        when(operLogMapper.selectCount(any())).thenReturn(2L);
        when(operLogMapper.selectList(any())).thenReturn(List.of(ok, failed));

        String csv = new String(service.export(
                new OperLogViews.Query(null, null, null, null, null, null, null, 7, 1, 1)),
                StandardCharsets.UTF_8);

        assertTrue(csv.startsWith("\uFEFF"));
        String[] lines = csv.substring(1).split("\n");
        assertEquals(3, lines.length);
        assertEquals("createdAt,moduleName,actionName,operatorName,role,targetType,targetNo,"
                + "summary,status,errorMsg,requestUri,costMs", lines[0]);
        assertTrue(lines[1].startsWith("\"2027-01-01 09:30:15\",\"库存\",\"调库存\",\"admin\",\"ADMIN\""));
        assertTrue(lines[1].contains("\"成功\""));
        assertTrue(lines[2].contains("\"失败\""));
        assertTrue(lines[2].contains("\"BizException: 库存不足\""));
    }

    @Test
    void exportRejectsTooManyRows() {
        when(operLogMapper.selectCount(any())).thenReturn(OperLogQueryService.MAX_EXPORT_ROWS + 1L);

        BizException ex = assertThrows(BizException.class, () -> service.export(
                new OperLogViews.Query(null, null, null, null, null, null, null, 7, 1, 1)));

        assertTrue(ex.getMessage().contains("超过 20000 行"));
    }

    private static OperLog row(String module, String action, String actionName, String operator,
                               int status, LocalDateTime createdAt) {
        OperLog row = new OperLog();
        row.setId(1L);
        row.setTenantId(0L);
        row.setModule(module);
        row.setAction(action);
        row.setActionName(actionName);
        row.setOperatorId(1L);
        row.setOperatorName(operator);
        row.setRole("ADMIN");
        row.setTargetType("sku");
        row.setTargetId(9L);
        row.setTargetNo("SP001-0001");
        row.setSummary("把「SP001-0001」库存从 50 调成 45");
        row.setStatus(status);
        row.setCostMs(12);
        row.setCreatedAt(createdAt);
        return row;
    }
}
