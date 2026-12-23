package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.ImportReport;
import com.yichen.mall.product.dto.ImportResult;
import com.yichen.mall.product.entity.Category;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.CategoryMapper;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.anyString;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 商品 CSV 导入导出单测（M44）：预览的各条校验分支 + 执行的落库计数与整批拒绝。
 */
class SpuImportServiceTest {

    private static final String HEADER =
            "spuNo,spuName,subTitle,categoryId,mainImage,spuStatus,skuNo,skuName,price,stock,skuStatus";

    private SpuMapper spuMapper;
    private SkuMapper skuMapper;
    private CategoryMapper categoryMapper;
    private SpuNoService spuNoService;
    private SpuImportService service;

    @BeforeEach
    void setUp() {
        spuMapper = mock(SpuMapper.class);
        skuMapper = mock(SkuMapper.class);
        categoryMapper = mock(CategoryMapper.class);
        spuNoService = mock(SpuNoService.class);
        // LambdaUpdateWrapper 需要实体的 TableInfo 缓存，单测里手动初始化
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Spu.class);
        TableInfoHelper.initTableInfo(assistant, Sku.class);
        service = new SpuImportService(new CsvCodec(), spuMapper, skuMapper, categoryMapper, spuNoService);
        when(categoryMapper.selectBatchIds(any())).thenReturn(List.of(category(3L)));
        when(spuMapper.insert(any(Spu.class))).thenAnswer(inv -> {
            Spu spu = inv.getArgument(0);
            spu.setId(200L);
            return 1;
        });
        when(skuMapper.insert(any(Sku.class))).thenAnswer(inv -> {
            Sku sku = inv.getArgument(0);
            sku.setId(300L);
            return 1;
        });
        when(spuNoService.ensureSpuNo(any(Spu.class))).thenReturn("SP000200");
        when(spuNoService.ensureSkuNo(any(Sku.class), anyString())).thenReturn("SP000200-0300");
    }

    @Test
    void previewCountsNewSpuWithTwoSkus() {
        ImportReport report = service.preview(csv(
                "     ,云岭手冲咖啡壶,1.2L 玻璃内胆,3,,1,,标准款,129.00,50,1",
                ",,,,,,,滤纸套装款,159.00,30,1"));

        assertEquals(2, report.getTotal());
        assertEquals(2, report.getValid());
        assertEquals(0, report.getInvalid());
        assertEquals(1, report.getWillCreateSpus());
        assertEquals(0, report.getWillUpdateSpus());
        assertEquals(2, report.getWillCreateSkus());
        assertTrue(report.getErrors().isEmpty());
    }

    @Test
    void previewUpdatesExistingSpuAndSku() {
        when(spuNoService.findByNo("SP000100")).thenReturn(spu(100L, "SP000100"));
        when(spuNoService.findSkuByNo("SP000100-1000")).thenReturn(sku(1000L, 100L));

        ImportReport report = service.preview(csv(
                "SP000100,改名后的商品,,3,,0,SP000100-1000,标准款,139.00,,1"));

        assertEquals(1, report.getWillUpdateSpus());
        assertEquals(1, report.getWillUpdateSkus());
        assertEquals(0, report.getWillCreateSpus());
        assertTrue(report.getErrors().isEmpty());
    }

    @Test
    void previewReportsMissingCategory() {
        ImportReport report = service.preview(csv("     ,新商品,,99,,1,,标准款,10.00,1,1"));

        assertEquals(1, report.getInvalid());
        assertEquals("categoryId", report.getErrors().get(0).getField());
        assertTrue(report.getErrors().get(0).getMessage().contains("分类不存在"));
    }

    @Test
    void previewReportsInvalidPrice() {
        ImportReport report = service.preview(csv("     ,新商品,,3,,1,,标准款,0,1,1"));

        assertEquals("price", report.getErrors().get(0).getField());
        assertTrue(report.getErrors().get(0).getMessage().contains("大于 0"));
        // 组内规格有错，这个商品不会落库，SPU 计数也必须是 0（避免「有错还报要新建 N 个」）
        assertEquals(0, report.getWillCreateSpus());
        assertEquals(0, report.getWillCreateSkus());
    }

    @Test
    void previewReportsUnknownSpuNo() {
        ImportReport report = service.preview(csv("SP999999,商品,,3,,1,,标准款,10.00,1,1"));

        assertEquals("spuNo", report.getErrors().get(0).getField());
        assertTrue(report.getErrors().get(0).getMessage().contains("商品编码不存在"));
    }

    @Test
    void previewRejectsDuplicatedSpuNo() {
        when(spuNoService.findByNo("SP000100")).thenReturn(spu(100L, "SP000100"));

        ImportReport report = service.preview(csv(
                "SP000100,商品,,3,,1,SP000100-1000,标准款,10.00,,1",
                "SP000100,商品,,3,,1,SP000100-1001,套装款,10.00,,1"));

        assertTrue(report.getErrors().stream().anyMatch(e -> e.getMessage().contains("重复出现")));
    }

    @Test
    void previewRejectsTooManySkusForNewSpu() {
        String[] lines = new String[51];
        for (int i = 0; i < lines.length; i++) {
            lines[i] = i == 0 ? "     ,大商品,,3,,1,,规格" + i + ",10.00,1,1" : ",,,,,,,规格" + i + ",10.00,1,1";
        }
        ImportReport report = service.preview(csv(lines));

        // 超过 50 个规格：每个多出来的行报错，预览不通过
        assertTrue(report.getInvalid() > 0);
    }

    @Test
    void previewWarnsWhenExistingSkuStockFilled() {
        when(spuNoService.findByNo("SP000100")).thenReturn(spu(100L, "SP000100"));
        when(spuNoService.findSkuByNo("SP000100-1000")).thenReturn(sku(1000L, 100L));

        ImportReport report = service.preview(csv("SP000100,商品,,3,,1,SP000100-1000,标准款,10.00,88,1"));

        assertEquals(1, report.getWarnings().size());
        assertTrue(report.getWarnings().get(0).getMessage().contains("库存列已忽略"));
        assertTrue(report.getErrors().isEmpty());
    }

    @Test
    void previewRejectsMissingRequiredHeader() {
        BizException ex = assertThrows(BizException.class, () -> service.preview(bytes("spuNo,spuName\nSP1,a\n")));
        assertTrue(ex.getMessage().contains("缺少必需列"));
    }

    @Test
    void previewRejectsTooManyRows() {
        String[] lines = new String[501];
        for (int i = 0; i < lines.length; i++) {
            lines[i] = i == 0 ? "     ,商品,,3,,1,,规格,10.00,1,1" : ",,,,,,,规格,10.00,1,1";
        }
        BizException ex = assertThrows(BizException.class, () -> service.preview(csv(lines)));
        assertTrue(ex.getMessage().contains("最多导入 500 行"));
    }

    @Test
    void previewRejectsEmptyFile() {
        assertThrows(BizException.class, () -> service.preview(new byte[0]));
        assertThrows(BizException.class, () -> service.preview(null));
    }

    @Test
    void previewRejectsContinuationWithoutHead() {
        ImportReport report = service.preview(csv(",,,,,,,标准款,10.00,1,1"));
        assertTrue(report.getErrors().get(0).getMessage().contains("第一行必须填写"));
    }

    @Test
    void previewRejectsNewSpuWithGivenSkuNo() {
        ImportReport report = service.preview(csv("     ,新商品,,3,,1,SP000200-0001,标准款,10.00,1,1"));
        assertTrue(report.getErrors().stream().anyMatch(e -> e.getMessage().contains("不能指定规格编码")));
    }

    @Test
    void previewRejectsSkuNoOfAnotherSpu() {
        when(spuNoService.findByNo("SP000100")).thenReturn(spu(100L, "SP000100"));
        when(spuNoService.findSkuByNo("SP000101-1005")).thenReturn(sku(1005L, 101L));

        ImportReport report = service.preview(csv("SP000100,商品,,3,,1,SP000101-1005,标准款,10.00,,1"));
        assertTrue(report.getErrors().stream().anyMatch(e -> e.getMessage().contains("不属于该商品")));
    }

    @Test
    void executeCreatesSpuAndSkus() {
        ImportResult result = service.execute(csv(
                "     ,云岭手冲咖啡壶,1.2L 玻璃内胆,3,,1,,标准款,129.005,50,1",
                ",,,,,,,滤纸套装款,159.00,,0"));

        assertEquals(1, result.getCreatedSpus());
        assertEquals(2, result.getCreatedSkus());
        assertEquals(0, result.getUpdatedSpus());
        verify(spuMapper).insert(any(Spu.class));
        verify(skuMapper, times(2)).insert(any(Sku.class));
        // 价格四舍五入到两位（129.005 → 129.01）
        verify(skuMapper).insert(argThat((Sku sku) -> sku.getPrice().compareTo(new BigDecimal("129.01")) == 0));
        // 第二行：库存留空默认 0，状态填 0 原样落库
        verify(skuMapper).insert(argThat((Sku sku) -> sku.getStock() == 0 && sku.getStatus() == 0));
    }

    @Test
    void executeUpdatesSpuAndSkuAndSkipsStock() {
        when(spuNoService.findByNo("SP000100")).thenReturn(spu(100L, "SP000100"));
        when(spuNoService.findSkuByNo("SP000100-1000")).thenReturn(sku(1000L, 100L));

        ImportResult result = service.execute(csv("SP000100,改名商品,,3,,0,SP000100-1000,新名,139.00,999,0"));

        assertEquals(1, result.getUpdatedSpus());
        assertEquals(1, result.getUpdatedSkus());
        assertEquals(1, result.getSkippedStockCells());
        verify(spuMapper).update(isNull(), any());
        verify(skuMapper).update(isNull(), any());
        verify(skuMapper, never()).insert(any(Sku.class));
    }

    @Test
    void executeRejectsWholeBatchWhenAnyError() {
        BizException ex = assertThrows(BizException.class, () -> service.execute(csv(
                "     ,好商品,,3,,1,,标准款,10.00,1,1",
                "     ,坏商品,,99,,1,,标准款,10.00,1,1")));

        assertTrue(ex.getMessage().contains("导入失败"));
        assertTrue(ex.getMessage().contains("分类不存在"));
        verify(spuMapper, never()).insert(any(Spu.class));
    }

    @Test
    void exportWritesBomHeaderAndKeepsSpuFieldsOnFirstRowOnly() {
        Spu spu = spu(100L, "SP000100");
        spu.setName("云岭手冲咖啡壶");
        spu.setCategoryId(3L);
        spu.setStatus(1);
        when(spuMapper.selectList(any())).thenReturn(List.of(spu));
        when(skuMapper.selectList(any())).thenReturn(List.of(sku(1000L, 100L), sku(1001L, 100L)));

        String csv = new String(service.exportCsv(null, null, null, null), StandardCharsets.UTF_8);
        String[] lines = csv.split("\n");

        assertTrue(csv.startsWith(CsvCodec.BOM));
        assertEquals(HEADER, lines[0].substring(1));
        assertTrue(lines[1].startsWith("SP000100,云岭手冲咖啡壶,"));
        assertTrue(lines[2].startsWith(",,,,,,"));
        assertEquals(3, lines.length);
    }

    @Test
    void templateContainsHeaderAndTwoSampleRows() {
        String csv = new String(service.templateCsv(), StandardCharsets.UTF_8);
        String[] lines = csv.split("\n");
        assertEquals(3, lines.length);
        assertEquals(HEADER, lines[0].substring(1));
        assertTrue(lines[1].contains("标准款"));
    }

    // ---------------------------------------------------------------- 辅助

    private byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** 表头 + 若干数据行。 */
    private byte[] csv(String... lines) {
        StringBuilder sb = new StringBuilder(HEADER).append('\n');
        for (String line : lines) {
            sb.append(line).append('\n');
        }
        return bytes(sb.toString());
    }

    private Category category(Long id) {
        Category category = new Category();
        category.setId(id);
        return category;
    }

    private Spu spu(Long id, String spuNo) {
        Spu spu = new Spu();
        spu.setId(id);
        spu.setSpuNo(spuNo);
        spu.setName("原商品名");
        spu.setCategoryId(3L);
        spu.setStatus(1);
        return spu;
    }

    private Sku sku(Long id, Long spuId) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setSpuId(spuId);
        sku.setSkuNo("SP000100-" + id);
        sku.setName("原规格名");
        sku.setPrice(new BigDecimal("10.00"));
        sku.setStock(5);
        sku.setStatus(1);
        return sku;
    }
}
