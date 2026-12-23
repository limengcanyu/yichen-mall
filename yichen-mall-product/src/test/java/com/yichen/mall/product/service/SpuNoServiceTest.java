package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantDirectory;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

/**
 * 商品/规格编码规则单测（M44）：自动号段、手填校验、先插后回写与并发兜底。
 */
class SpuNoServiceTest {

    private SpuMapper spuMapper;
    private SkuMapper skuMapper;
    private TenantDirectory tenantDirectory;
    private SpuNoService service;

    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Spu.class);
        TableInfoHelper.initTableInfo(assistant, Sku.class);
    }

    @BeforeEach
    void setUp() {
        spuMapper = mock(SpuMapper.class);
        skuMapper = mock(SkuMapper.class);
        tenantDirectory = mock(TenantDirectory.class);
        service = new SpuNoService(spuMapper, skuMapper, tenantDirectory);
    }

    @Test
    void generatesSpuNoFromId() {
        assertEquals("SP000001", service.generateSpuNo(1L));
        assertEquals("SP1234567", service.generateSpuNo(1234567L));
    }

    @Test
    void generatesSkuNoUnderSpuPrefix() {
        assertEquals("SP000001-0007", service.generateSkuNo("SP000001", 7L));
        assertEquals("SP000001-12345", service.generateSkuNo("SP000001", 12345L));
    }

    @Test
    void normalizesCustomSpuNoToUpperCaseAndTrims() {
        assertEquals("SPRING-01", service.normalizeSpuNo("  spring-01 "));
        assertNull(service.normalizeSpuNo("   "));
        assertNull(service.normalizeSpuNo(null));
    }

    @Test
    void rejectsIllegalCharactersAndTooLongNo() {
        BizException illegal = assertThrows(BizException.class, () -> service.normalizeSpuNo("商品编码"));
        assertTrue(illegal.getMessage().contains("只能由字母"));

        BizException tooLong = assertThrows(BizException.class,
                () -> service.normalizeSpuNo("A".repeat(33)));
        assertTrue(tooLong.getMessage().contains("过长"));
    }

    @Test
    void rejectsReservedAutoSpuNo() {
        BizException ex = assertThrows(BizException.class, () -> service.normalizeSpuNo("sp000100"));
        assertTrue(ex.getMessage().contains("系统自动号段"));

        // SP+任意位数字都算自动号段，不走「长度不足就当手填码」的后门
        assertThrows(BizException.class, () -> service.normalizeSpuNo("SP1"));
        assertThrows(BizException.class, () -> service.normalizeSpuNo("SP001"));
        assertThrows(BizException.class, () -> service.normalizeSpuNo("SP12345678"));
    }

    @Test
    void skuNoMustCarrySpuPrefix() {
        assertEquals("SPRING-01-A1", service.normalizeSkuNo("spring-01-a1", "SPRING-01"));

        BizException ex = assertThrows(BizException.class,
                () -> service.normalizeSkuNo("OTHER-01", "SPRING-01"));
        assertTrue(ex.getMessage().contains("必须以商品编码"));
    }

    @Test
    void skuNoRejectsAutoSegmentButAllowsOtherNumericTail() {
        BizException ex = assertThrows(BizException.class,
                () -> service.normalizeSkuNo("sp000100-9001", "SP000100"));
        assertTrue(ex.getMessage().contains("系统自动号段"));

        assertEquals("HAND-0001", service.normalizeSkuNo("hand-0001", "HAND"));
    }

    @Test
    void duplicateSpuNoIsRejected() {
        when(spuMapper.selectCount(any())).thenReturn(1L);
        BizException ex = assertThrows(BizException.class,
                () -> service.assertSpuNoAvailable("SPRING-01", null));
        assertTrue(ex.getMessage().contains("商品编码已存在"));
    }

    @Test
    void duplicateSkuNoIsRejected() {
        when(skuMapper.selectCount(any())).thenReturn(1L);
        BizException ex = assertThrows(BizException.class,
                () -> service.assertSkuNoAvailable("SP000001-0001", null));
        assertTrue(ex.getMessage().contains("规格编码已存在"));
    }

    @Test
    void nullNoSkipsUniquenessCheck() {
        service.assertSpuNoAvailable(null, null);
        service.assertSkuNoAvailable(null, null);
        verify(spuMapper, never()).selectCount(any());
        verify(skuMapper, never()).selectCount(any());
    }

    @Test
    void ensureSpuNoKeepsExisting() {
        Spu spu = spu(9L, "HAND-9");
        assertEquals("HAND-9", service.ensureSpuNo(spu));
        verify(spuMapper, never()).fillSpuNo(anyLong(), any());
    }

    @Test
    void ensureSpuNoFillsGeneratedNo() {
        Spu spu = spu(9L, null);
        when(spuMapper.fillSpuNo(9L, "SP000009")).thenReturn(1);

        assertEquals("SP000009", service.ensureSpuNo(spu));
        assertEquals("SP000009", spu.getSpuNo());
    }

    @Test
    void ensureSpuNoFallsBackToLatestWhenConcurrentWrite() {
        Spu spu = spu(9L, null);
        when(spuMapper.fillSpuNo(9L, "SP000009")).thenReturn(0);
        when(spuMapper.selectById(9L)).thenReturn(spu(9L, "SP000009"));

        assertEquals("SP000009", service.ensureSpuNo(spu));
    }

    @Test
    void ensureSpuNoThrowsWhenWriteLost() {
        when(spuMapper.fillSpuNo(9L, "SP000009")).thenReturn(0);
        when(spuMapper.selectById(9L)).thenReturn(spu(9L, null));

        BizException ex = assertThrows(BizException.class, () -> service.ensureSpuNo(spu(9L, null)));
        assertTrue(ex.getMessage().contains("写入失败"));
    }

    @Test
    void ensureSkuNoFillsGeneratedNo() {
        Sku sku = sku(7L, null);
        when(skuMapper.fillSkuNo(7L, "SP000001-0007")).thenReturn(1);

        assertEquals("SP000001-0007", service.ensureSkuNo(sku, "SP000001"));
        assertEquals("SP000001-0007", sku.getSkuNo());
    }

    @Test
    void ensureSkuNoFallsBackToLatestWhenConcurrentWrite() {
        Sku sku = sku(7L, null);
        when(skuMapper.fillSkuNo(7L, "SP000001-0007")).thenReturn(0);
        when(skuMapper.selectById(7L)).thenReturn(sku(7L, "SP000001-0007"));

        assertEquals("SP000001-0007", service.ensureSkuNo(sku, "SP000001"));
    }

    @Test
    void findByNoReturnsNullOnBlankAndMapsResult() {
        assertNull(service.findByNo(" "));
        assertNull(service.findSkuByNo(null));

        Spu spu = spu(3L, "SP000003");
        when(spuMapper.selectOne(any())).thenReturn(spu);
        Sku sku = sku(4L, "SP000003-0004");
        when(skuMapper.selectOne(any())).thenReturn(sku);

        assertSame(spu, service.findByNo("SP000003"));
        assertSame(sku, service.findSkuByNo("SP000003-0004"));
    }

    private Spu spu(Long id, String spuNo) {
        Spu spu = new Spu();
        spu.setId(id);
        spu.setSpuNo(spuNo);
        return spu;
    }

    private Sku sku(Long id, String skuNo) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setSkuNo(skuNo);
        return sku;
    }

    @Test
    void backfillMissingRunsPerEnabledTenantAndSumsRows() {
        when(tenantDirectory.enabledTenantIds()).thenReturn(java.util.List.of(0L, 7L));
        // 平台自营补 2 个 SPU + 3 个 SKU，子店补 0
        when(spuMapper.backfillSpuNo()).thenReturn(2, 0);
        when(skuMapper.backfillSkuNo()).thenReturn(3, 0);

        assertEquals(5, service.backfillMissing());
        // 逐租户各跑一遍（两店 × (SPU+SKU) = 4 次）
        verify(spuMapper, times(2)).backfillSpuNo();
        verify(skuMapper, times(2)).backfillSkuNo();
    }
}
