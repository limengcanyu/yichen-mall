package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.SkuStockRequest;
import com.yichen.mall.product.dto.StockImportReport;
import com.yichen.mall.product.dto.StockImportResult;
import com.yichen.mall.product.dto.StockImportRow;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 库存批量调整单测（M44-3）：SET/DELTA 的「当前 → 目标」、各条拒绝分支、执行逐条调调库存。
 */
class SkuStockImportServiceTest {

    private static final String HEADER = "skuNo,mode,value";

    private SkuMapper skuMapper;
    private SpuMapper spuMapper;
    private SpuNoService spuNoService;
    private SkuStockService skuStockService;
    private SkuStockImportService service;

    @BeforeEach
    void setUp() {
        skuMapper = mock(SkuMapper.class);
        spuMapper = mock(SpuMapper.class);
        spuNoService = mock(SpuNoService.class);
        skuStockService = mock(SkuStockService.class);
        // LambdaQueryWrapper 需要实体的 TableInfo 缓存，单测里手动初始化
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Spu.class);
        TableInfoHelper.initTableInfo(assistant, Sku.class);
        service = new SkuStockImportService(new CsvCodec(), skuMapper, spuMapper, spuNoService, skuStockService);
        when(spuNoService.findSkuByNo("SP000100-1000")).thenReturn(sku(1000L, 100L, 120));
        when(spuNoService.findSkuByNo("SP000100-1001")).thenReturn(sku(1001L, 100L, 3));
        when(spuMapper.selectById(100L)).thenReturn(spu(100L));
    }

    @Test
    void previewComputesDeltaAndSetTargets() {
        StockImportReport report = service.preview(csv("SP000100-1000,DELTA,20", "SP000100-1001,SET,35"));

        assertEquals(2, report.getTotal());
        assertEquals(2, report.getValid());
        assertEquals(0, report.getInvalid());
        StockImportRow first = report.getRows().get(0);
        assertEquals(120, first.getStockBefore());
        assertEquals(140, first.getStockAfter());
        assertTrue(first.isValid());
        assertNull(first.getMessage());
        assertEquals("SP000100", first.getSpuNo());
        assertEquals(35, report.getRows().get(1).getStockAfter());
    }

    @Test
    void previewAcceptsLowerCaseModeAndTrimsCells() {
        StockImportReport report = service.preview(csv("  sp000100-1000 , delta , 5 "));

        StockImportRow row = report.getRows().get(0);
        assertEquals("SP000100-1000", row.getSkuNo());
        assertEquals(SkuStockRequest.MODE_DELTA, row.getMode());
        assertEquals(125, row.getStockAfter());
        assertTrue(row.isValid());
    }

    @Test
    void previewRejectsUnknownSkuNo() {
        StockImportReport report = service.preview(csv("SP999999-0001,SET,1"));

        assertTrue(report.getRows().get(0).getMessage().contains("规格编码不存在"));
        assertEquals(1, report.getInvalid());
    }

    @Test
    void previewRejectsDuplicatedSkuNo() {
        StockImportReport report = service.preview(csv("SP000100-1000,DELTA,1", "SP000100-1000,DELTA,2"));

        assertTrue(report.getRows().get(1).getMessage().contains("重复出现"));
        assertEquals(1, report.getValid());
    }

    @Test
    void previewRejectsBadModeAndBadValue() {
        StockImportReport report = service.preview(csv("SP000100-1000,PLUS,1", "SP000100-1001,DELTA,abc"));

        assertTrue(report.getRows().get(0).getMessage().contains("SET 或 DELTA"));
        assertTrue(report.getRows().get(1).getMessage().contains("必须是整数"));
    }

    @Test
    void previewRejectsNegativeSetAndOverDeduct() {
        StockImportReport report = service.preview(csv("SP000100-1000,SET,-1", "SP000100-1001,DELTA,-5"));

        assertTrue(report.getRows().get(0).getMessage().contains("不能为负数"));
        StockImportRow over = report.getRows().get(1);
        assertTrue(over.getMessage().contains("库存不足"));
        assertTrue(over.getMessage().contains("当前 3"));
        assertNull(over.getStockAfter());
    }

    @Test
    void previewSkipsBlankRowsAndCountsOnlyData() {
        StockImportReport report = service.preview(csv("", "SP000100-1000,DELTA,1", ",,"));

        assertEquals(1, report.getTotal());
        assertEquals(2, report.getRows().get(0).getLine());
    }

    @Test
    void previewRejectsMissingHeaderAndEmptyFile() {
        assertTrue(assertThrows(BizException.class, () -> service.preview(bytes("skuNo,mode\nA,SET\n")))
                .getMessage().contains("缺少必需列"));
        assertThrows(BizException.class, () -> service.preview(new byte[0]));
        assertThrows(BizException.class, () -> service.preview(null));
    }

    @Test
    void previewRejectsTooManyRows() {
        String[] lines = new String[501];
        for (int i = 0; i < lines.length; i++) {
            lines[i] = "SP000100-1000,DELTA,1";
        }
        BizException ex = assertThrows(BizException.class, () -> service.preview(csv(lines)));
        assertTrue(ex.getMessage().contains("最多导入 500 行"));
    }

    @Test
    void executeAdjustsEveryRowThroughStockService() {
        AtomicReference<String> mode = new AtomicReference<>();
        AtomicReference<Integer> value = new AtomicReference<>();
        when(skuStockService.adjust(anyLong(), any(SkuStockRequest.class))).thenAnswer(inv -> {
            mode.set(inv.<SkuStockRequest>getArgument(1).getMode());
            value.set(inv.<SkuStockRequest>getArgument(1).getValue());
            return null;
        });

        StockImportResult result = service.execute(csv("SP000100-1000,DELTA,20", "SP000100-1001,SET,35"));

        assertEquals(2, result.getAdjusted());
        assertEquals(52, result.getNetChange());
        verify(skuStockService, times(2)).adjust(anyLong(), any(SkuStockRequest.class));
        assertEquals(SkuStockRequest.MODE_SET, mode.get());
        assertEquals(35, value.get());
    }

    @Test
    void executeRejectsWholeBatchWhenAnyRowInvalid() {
        BizException ex = assertThrows(BizException.class, () -> service.execute(csv(
                "SP000100-1000,DELTA,20", "SP999999-0001,SET,1")));

        assertTrue(ex.getMessage().contains("1 行不可执行"));
        assertTrue(ex.getMessage().contains("第 3 行"));
        verify(skuStockService, never()).adjust(anyLong(), any(SkuStockRequest.class));
    }

    @Test
    void exportWritesBomHeaderAndSkuFields() {
        Sku sku = sku(1000L, 100L, 120);
        sku.setSkuNo("SP000100-1000");
        when(skuMapper.selectList(any())).thenReturn(List.of(sku));
        when(spuMapper.selectBatchIds(any())).thenReturn(List.of(spu(100L)));

        String csv = new String(service.exportCsv(null, null), StandardCharsets.UTF_8);
        String[] lines = csv.split("\n");

        assertTrue(csv.startsWith(CsvCodec.BOM));
        assertEquals("skuNo,spuNo,spuName,skuName,price,stock,lockedStock,status", lines[0].substring(1));
        assertEquals("SP000100-1000,SP000100,咖啡壶,标准款,10.00,120,0,1", lines[1]);
        assertTrue(service.exportFileName().startsWith("skus-"));
    }

    @Test
    void exportFiltersByKeywordMatchingSpuName() {
        when(spuMapper.selectList(any())).thenReturn(List.of(spu(100L)));
        when(skuMapper.selectList(any())).thenReturn(List.of());

        service.exportCsv(null, "咖啡");
        verify(skuMapper).selectList(any());
        verify(spuMapper).selectList(any());
        verify(spuMapper, never()).selectBatchIds(any());
    }

    @Test
    void templateHasHeaderAndTwoSamples() {
        String csv = new String(service.templateCsv(), StandardCharsets.UTF_8);
        String[] lines = csv.split("\n");
        assertEquals(3, lines.length);
        assertEquals(HEADER, lines[0].substring(1));
        assertTrue(lines[1].contains("DELTA"));
        assertTrue(lines[2].contains("SET"));
    }

    // ---------------------------------------------------------------- 辅助

    private byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private byte[] csv(String... lines) {
        StringBuilder sb = new StringBuilder(HEADER).append('\n');
        for (String line : lines) {
            sb.append(line).append('\n');
        }
        return bytes(sb.toString());
    }

    private Sku sku(Long id, Long spuId, int stock) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setSpuId(spuId);
        sku.setSkuNo("SP000100-" + id);
        sku.setName("标准款");
        sku.setPrice(new BigDecimal("10.00"));
        sku.setStock(stock);
        sku.setLockedStock(0);
        sku.setStatus(1);
        return sku;
    }

    private Spu spu(Long id) {
        Spu spu = new Spu();
        spu.setId(id);
        spu.setSpuNo("SP000100");
        spu.setName("咖啡壶");
        return spu;
    }
}
