package com.yichen.mall.product.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.PriceImportReport;
import com.yichen.mall.product.dto.PriceImportResult;
import com.yichen.mall.product.dto.PriceImportRow;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SpuMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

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
 * 批量改价单测（M50）：CSV 边界、价格四类拒绝、相同价判有效、执行四计数与整批拒绝。
 */
class SkuPriceImportServiceTest {

    private static final String HEADER = "skuNo,price";

    private SpuMapper spuMapper;
    private SpuNoService spuNoService;
    private SkuPriceService skuPriceService;
    private SkuPriceImportService service;

    @BeforeEach
    void setUp() {
        spuMapper = mock(SpuMapper.class);
        spuNoService = mock(SpuNoService.class);
        skuPriceService = mock(SkuPriceService.class);
        service = new SkuPriceImportService(new CsvCodec(), spuMapper, spuNoService, skuPriceService);
        when(spuNoService.findSkuByNo("SP000100-1000")).thenReturn(sku(1000L, "2199.00"));
        when(spuNoService.findSkuByNo("SP000100-1001")).thenReturn(sku(1001L, "899.00"));
        when(spuMapper.selectById(100L)).thenReturn(spu(100L));
    }

    @Test
    void templateHasHeaderAndTwoSamples() {
        String csv = new String(service.templateCsv(), StandardCharsets.UTF_8);
        String[] lines = csv.split("\n");
        assertEquals(3, lines.length);
        assertEquals(HEADER, lines[0].substring(1));
        assertTrue(lines[1].contains("SP000100-1000"));
        assertTrue(lines[2].contains("2399.00"));
    }

    @Test
    void previewGivesBeforeAndAfterPerRow() {
        PriceImportReport report = service.preview(csv("SP000100-1000,1999.00", "SP000100-1001,1099.5"));

        assertEquals(2, report.getTotal());
        assertEquals(2, report.getValid());
        PriceImportRow first = report.getRows().get(0);
        assertEquals(2, first.getLine());
        assertEquals("SP000100", first.getSpuNo());
        assertEquals(0, new BigDecimal("2199.00").compareTo(first.getPriceBefore()));
        assertEquals(0, new BigDecimal("1999.00").compareTo(first.getPriceAfter()));
        assertEquals(0, new BigDecimal("1099.50").compareTo(report.getRows().get(1).getPriceAfter()));
    }

    @Test
    void previewAcceptsSamePriceAsUnchangedRow() {
        PriceImportReport report = service.preview(csv("SP000100-1000,2199"));

        assertEquals(1, report.getValid());
        assertEquals(0, new BigDecimal("2199.00").compareTo(report.getRows().get(0).getPriceAfter()));
    }

    @Test
    void previewRejectsMissingPriceColumn() {
        BizException e = assertThrows(BizException.class,
                () -> service.preview(bytes("skuNo\nSP000100-1000\n")));

        assertTrue(e.getMessage().contains("缺少必需列"));
        assertTrue(e.getMessage().contains("price"));
    }

    @Test
    void previewRejectsEmptyUpload() {
        BizException e = assertThrows(BizException.class, () -> service.preview(new byte[0]));

        assertTrue(e.getMessage().contains("请上传 CSV 文件"));
    }

    @Test
    void previewRejectsEmptyContent() {
        // 只有换行：CsvCodec 会丢弃全空行，解析结果为空表
        BizException e = assertThrows(BizException.class, () -> service.preview(bytes("\n\n")));

        assertTrue(e.getMessage().contains("文件内容为空"));
    }

    @Test
    void previewRejectsOversizeFile() {
        byte[] big = new byte[2 * 1024 * 1024 + 1];

        BizException e = assertThrows(BizException.class, () -> service.preview(big));

        assertTrue(e.getMessage().contains("2MB"));
    }

    @Test
    void previewRejectsTooManyRows() {
        StringBuilder sb = new StringBuilder(HEADER).append('\n');
        for (int i = 0; i < 501; i++) {
            sb.append("SP000100-1000,").append(i + 1).append('\n');
        }

        BizException e = assertThrows(BizException.class, () -> service.preview(bytes(sb.toString())));

        assertTrue(e.getMessage().contains("500"));
    }

    @Test
    void previewRejectsDuplicateSkuNoInFile() {
        PriceImportReport report = service.preview(csv("SP000100-1000,1999", "SP000100-1000,1899"));

        assertEquals(2, report.getTotal());
        assertEquals(1, report.getValid());
        assertTrue(report.getRows().get(1).getMessage().contains("重复"));
        assertNull(report.getRows().get(1).getPriceAfter());
    }

    @Test
    void previewSkipsBlankRows() {
        PriceImportReport report = service.preview(csv("SP000100-1000,1999", ",", ""));

        assertEquals(1, report.getTotal());
        assertEquals(1, report.getValid());
    }

    @Test
    void previewRejectsUnknownSkuNo() {
        PriceImportReport report = service.preview(csv("SP999999-9999,1999"));

        assertEquals(0, report.getValid());
        assertTrue(report.getRows().get(0).getMessage().contains("规格编码不存在"));
    }

    @Test
    void previewRejectsMalformedPrice() {
        PriceImportReport report = service.preview(csv("SP000100-1000,abc"));

        assertTrue(report.getRows().get(0).getMessage().contains("格式不正确"));
    }

    @Test
    void previewRejectsThreeDecimalsAndZero() {
        PriceImportReport report = service.preview(csv("SP000100-1000,19.999", "SP000100-1001,0"));

        assertTrue(report.getRows().get(0).getMessage().contains("最多两位小数"));
        assertTrue(report.getRows().get(1).getMessage().contains("必须大于 0"));
        assertEquals(0, report.getValid());
    }

    @Test
    void previewRejectsMissingSkuNo() {
        PriceImportReport report = service.preview(csv(",1999"));

        assertTrue(report.getRows().get(0).getMessage().contains("规格编码不能为空"));
    }

    @Test
    void executeCountsRaisedLoweredAndUnchanged() {
        when(skuPriceService.change(anyLong(), any())).thenAnswer(invocation -> {
            Long id = invocation.getArgument(0);
            BigDecimal after = invocation.getArgument(1);
            BigDecimal before = after.compareTo(new BigDecimal("1000")) > 0
                    ? new BigDecimal("900.00")
                    : new BigDecimal("1899.00");
            if (id == 1002L) {
                before = after;
            }
            return new SkuPriceService.PriceChange(id, "SP000100-" + id, "标准款", before, after);
        });
        when(spuNoService.findSkuByNo("SP000100-1002")).thenReturn(sku(1002L, "1099.00"));

        PriceImportResult result = service.execute(csv(
                "SP000100-1000,1999.00", "SP000100-1001,999.00", "SP000100-1002,1099.00"));

        assertEquals(3, result.getAdjusted());
        assertEquals(1, result.getRaised());
        assertEquals(1, result.getLowered());
        assertEquals(1, result.getUnchanged());
        verify(skuPriceService, times(3)).change(anyLong(), any());
    }

    @Test
    void executeRejectsWholeBatchWhenAnyRowInvalid() {
        BizException e = assertThrows(BizException.class,
                () -> service.execute(csv("SP000100-1000,1999", "SP000100-1000,1899")));

        assertTrue(e.getMessage().contains("1 行不可执行"));
        verify(skuPriceService, never()).change(anyLong(), any());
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

    private Sku sku(Long id, String price) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setSpuId(100L);
        sku.setSkuNo("SP000100-" + id);
        sku.setName("标准款");
        sku.setPrice(new BigDecimal(price));
        sku.setStock(10);
        sku.setLockedStock(0);
        sku.setStatus(1);
        return sku;
    }

    private Spu spu(Long id) {
        Spu spu = new Spu();
        spu.setId(id);
        spu.setSpuNo("SP000100");
        spu.setName("星辰 X5 Pro");
        return spu;
    }
}
