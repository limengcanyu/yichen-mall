package com.yichen.mall.product.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Supplier;
import com.yichen.mall.product.mapper.SupplierMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 供应商编码规则单测（M57）：自动号段、手填校验、先插后回写与回查兜底。
 */
class SupplierNoServiceTest {

    private SupplierMapper supplierMapper;
    private SupplierNoService service;

    @BeforeEach
    void setUp() {
        supplierMapper = mock(SupplierMapper.class);
        service = new SupplierNoService(supplierMapper);
    }

    @Test
    void generatePadsIdToFourDigits() {
        assertEquals("SUP0001", service.generate(1L));
        assertEquals("SUP9999", service.generate(9999L));
        assertEquals("SUP12345", service.generate(12345L));
    }

    @Test
    void normalizeTreatsBlankAsUnset() {
        assertNull(service.normalize(null));
        assertNull(service.normalize("   "));
    }

    @Test
    void normalizeTrimsAndUppercases() {
        assertEquals("GYS-SH-01", service.normalize("  gys-sh-01 "));
    }

    @Test
    void normalizeRejectsReservedAutoSegment() {
        // SP001 这类「看着像自动码实为手填」的口子不留（同 M44 商品编码）
        BizException ex = assertThrows(BizException.class, () -> service.normalize("SUP001"));
        assertTrue(ex.getMessage().contains("自动号段"));
        assertThrows(BizException.class, () -> service.normalize("SUP0001"));
    }

    @Test
    void normalizeRejectsIllegalCode() {
        assertThrows(BizException.class, () -> service.normalize("A"));          // 少于 2 位
        assertThrows(BizException.class, () -> service.normalize("-ABC"));       // 首字符非字母数字
        assertThrows(BizException.class, () -> service.normalize("上海供应链"));  // 非 ASCII
        assertThrows(BizException.class, () -> service.normalize("A B C"));      // 含空格
        assertThrows(BizException.class, () -> service.normalize("A".repeat(33))); // 超长
    }

    @Test
    void ensureCodeKeepsExistingCode() {
        Supplier supplier = new Supplier();
        supplier.setId(7L);
        supplier.setCode("GYS-SH-01");

        assertEquals("GYS-SH-01", service.ensureCode(supplier));
        verify(supplierMapper, never()).fillCode(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void ensureCodeWritesGeneratedCodeAndReturnsIt() {
        Supplier supplier = new Supplier();
        supplier.setId(12L);
        when(supplierMapper.fillCode(12L, "SUP0012")).thenReturn(1);

        assertEquals("SUP0012", service.ensureCode(supplier));
        assertEquals("SUP0012", supplier.getCode());
    }

    @Test
    void ensureCodeFallsBackToRereadWhenUpdateMisses() {
        Supplier supplier = new Supplier();
        supplier.setId(12L);
        when(supplierMapper.fillCode(12L, "SUP0012")).thenReturn(0);
        Supplier latest = new Supplier();
        latest.setId(12L);
        latest.setCode("GYS-SZ-09");
        when(supplierMapper.selectById(12L)).thenReturn(latest);

        assertEquals("GYS-SZ-09", service.ensureCode(supplier));
        assertEquals("GYS-SZ-09", supplier.getCode());
    }

    @Test
    void ensureCodeThrowsWhenStillBlankAfterRetry() {
        Supplier supplier = new Supplier();
        supplier.setId(12L);
        when(supplierMapper.fillCode(12L, "SUP0012")).thenReturn(0);
        when(supplierMapper.selectById(12L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.ensureCode(supplier));
        assertTrue(ex.getMessage().contains("供应商编码写入失败"));
    }
}
