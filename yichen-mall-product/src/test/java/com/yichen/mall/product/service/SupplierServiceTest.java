package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.SupplierRequest;
import com.yichen.mall.product.entity.Supplier;
import com.yichen.mall.product.mapper.SupplierMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 供应商主数据（M57）：编码/名称唯一、只启停不删除、「关联 SKU」计数、SKU 挂供应商校验。
 */
class SupplierServiceTest {

    private SupplierMapper supplierMapper;
    private SupplierNoService supplierNoService;
    private SupplierService service;

    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Supplier.class);
    }

    @BeforeEach
    void setUp() {
        supplierMapper = mock(SupplierMapper.class);
        supplierNoService = mock(SupplierNoService.class);
        service = new SupplierService(supplierMapper, supplierNoService);
    }

    // ---------- 列表 ----------

    @Test
    void pageReturnsRowsWithSkuCount() {
        Supplier supplier = supplier(3L, "SUP0003", "云栖自营仓", 1);
        Page<Supplier> page = new Page<>(1, 10);
        page.setTotal(1);
        page.setRecords(List.of(supplier));
        when(supplierMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(supplierMapper.countSkuBySupplier())
                .thenReturn(List.of(new SupplierMapper.SupplierSkuCount(3L, 9L)));

        PageResult<Map<String, Object>> result = service.page("云栖", 1, 1, 10);

        assertEquals(1L, result.getTotal());
        assertEquals("SUP0003", result.getRecords().get(0).get("code"));
        assertEquals(9L, result.getRecords().get(0).get("skuCount"));
    }

    @Test
    void pageDefaultsSkuCountToZero() {
        Page<Supplier> page = new Page<>(1, 10);
        page.setRecords(List.of(supplier(3L, "SUP0003", "云栖自营仓", 1)));
        when(supplierMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(supplierMapper.countSkuBySupplier()).thenReturn(List.of());

        assertEquals(0L, service.page(null, null, 0, 0).getRecords().get(0).get("skuCount"));
    }

    // ---------- 新建 ----------

    @Test
    void createGeneratesCodeWhenBlank() {
        when(supplierNoService.normalize(null)).thenReturn(null);
        when(supplierMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(supplierMapper.insert(any(Supplier.class))).thenAnswer(invocation -> {
            Supplier inserted = invocation.getArgument(0);
            inserted.setId(21L);
            return 1;
        });
        when(supplierNoService.ensureCode(any(Supplier.class))).thenReturn("SUP0021");
        when(supplierMapper.selectById(21L)).thenReturn(supplier(21L, "SUP0021", "华东数码供应链", 1));

        Map<String, Object> created = service.create(
                new SupplierRequest.Create(null, " 华东数码供应链 ", "陈立", "021-55660011", " 上海 ", 30, true, null));

        assertEquals("SUP0021", created.get("code"));
        assertEquals(1, created.get("status"));
        verify(supplierNoService).ensureCode(any(Supplier.class));
    }

    @Test
    void createRejectsDuplicateCode() {
        when(supplierNoService.normalize("GYS-SH-01")).thenReturn("GYS-SH-01");
        when(supplierMapper.selectCount(any(Wrapper.class))).thenReturn(1L);

        BizException ex = assertThrows(BizException.class, () -> service.create(
                new SupplierRequest.Create("GYS-SH-01", "华东数码供应链", null, null, null, 30, null, null)));
        assertTrue(ex.getMessage().contains("供应商编码已存在"));
        verify(supplierMapper, never()).insert(any(Supplier.class));
    }

    @Test
    void createRejectsDuplicateName() {
        when(supplierNoService.normalize(null)).thenReturn(null);
        // 第一次查编码（code 为 null 直接跳过）、第一次查名称命中 → 抛错
        when(supplierMapper.selectCount(any(Wrapper.class))).thenReturn(1L);

        BizException ex = assertThrows(BizException.class, () -> service.create(
                new SupplierRequest.Create(null, "华东数码供应链", null, null, null, 30, null, null)));
        assertTrue(ex.getMessage().contains("供应商名称已存在"));
    }

    // ---------- 编辑 / 启停 ----------

    @Test
    void updateRejectsUnknownSupplier() {
        when(supplierMapper.selectById(404L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.update(404L,
                new SupplierRequest.Update("华东数码供应链", null, null, null, 30, null, null)));
        assertTrue(ex.getMessage().contains("供应商不存在"));
    }

    @Test
    void updateRejectsNameTakenByAnotherSupplier() {
        when(supplierMapper.selectById(1L)).thenReturn(supplier(1L, "SUP0001", "华东数码供应链", 1));
        when(supplierMapper.selectCount(any(Wrapper.class))).thenReturn(1L);

        BizException ex = assertThrows(BizException.class, () -> service.update(1L,
                new SupplierRequest.Update("深圳优选电子", null, null, null, 30, null, null)));
        assertTrue(ex.getMessage().contains("供应商名称已存在"));
        verify(supplierMapper, never()).update(isNull(), any(Wrapper.class));
    }

    @Test
    void updateClearsBlankOptionalFields() {
        when(supplierMapper.selectById(1L)).thenReturn(supplier(1L, "SUP0001", "华东数码供应链", 1));
        when(supplierMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(supplierMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(supplierMapper.countSkuBySupplier()).thenReturn(List.of());

        Map<String, Object> updated = service.update(1L,
                new SupplierRequest.Update("华东数码供应链", "  ", "021-55660011", null, 30, null, "  "));

        // 空白串归一成 null 清空，而不是写进库
        assertNull(updated.get("contact"));
        assertNull(updated.get("address"));
    }

    @Test
    void updateStatusRejectsUnknownSupplier() {
        when(supplierMapper.selectById(404L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.updateStatus(404L, 0));
        assertTrue(ex.getMessage().contains("供应商不存在"));
    }

    @Test
    void updateStatusThrowsWhenConditionalUpdateMisses() {
        when(supplierMapper.selectById(1L)).thenReturn(supplier(1L, "SUP0001", "华东数码供应链", 1));
        when(supplierMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> service.updateStatus(1L, 0));
        assertTrue(ex.getMessage().contains("供应商不存在"));
    }

    @Test
    void updateStatusPassesThrough() {
        when(supplierMapper.selectById(1L)).thenReturn(supplier(1L, "SUP0001", "华东数码供应链", 1));
        when(supplierMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

        service.updateStatus(1L, 0);

        verify(supplierMapper).update(isNull(), any(Wrapper.class));
    }

    // ---------- 供 SKU 引用 ----------

    @Test
    void requireThrowsWhenMissing() {
        when(supplierMapper.selectById(9L)).thenReturn(null);
        assertThrows(BizException.class, () -> service.require(9L));
    }

    @Test
    void normalizeSkuSupplierPassesNullAndValidatesExistence() {
        assertNull(service.normalizeSkuSupplier(null));
        verify(supplierMapper, never()).selectById(anyLong());

        when(supplierMapper.selectById(5L)).thenReturn(supplier(5L, "SUP0005", "深圳优选电子", 1));
        assertEquals(5L, service.normalizeSkuSupplier(5L));

        when(supplierMapper.selectById(404L)).thenReturn(null);
        assertThrows(BizException.class, () -> service.normalizeSkuSupplier(404L));
    }

    @Test
    void byIdsReturnsEmptyMapForEmptyInput() {
        assertTrue(service.byIds(List.of()).isEmpty());
        assertTrue(service.byIds(null).isEmpty());
        verify(supplierMapper, never()).selectList(any(Wrapper.class));
    }

    @Test
    void byIdsMapsSuppliersById() {
        when(supplierMapper.selectList(any(Wrapper.class))).thenReturn(List.of(
                supplier(1L, "SUP0001", "华东数码供应链", 1),
                supplier(2L, "SUP0002", "深圳优选电子", 0)));

        Map<Long, Supplier> map = service.byIds(List.of(1L, 2L));

        assertEquals(2, map.size());
        assertEquals("深圳优选电子", map.get(2L).getName());
    }

    @Test
    void createPersistsPayRequiresInvoiceSwitch() {
        when(supplierNoService.normalize(null)).thenReturn(null);
        when(supplierMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(supplierMapper.insert(any(Supplier.class))).thenAnswer(invocation -> {
            Supplier inserted = invocation.getArgument(0);
            inserted.setId(22L);
            return 1;
        });
        when(supplierNoService.ensureCode(any(Supplier.class))).thenReturn("SUP0022");
        Supplier saved = supplier(22L, "SUP0022", "华东数码供应链", 1);
        saved.setPayRequiresInvoice(1);
        when(supplierMapper.selectById(22L)).thenReturn(saved);

        Map<String, Object> created = service.create(
                new SupplierRequest.Create(null, "华东数码供应链", null, null, null, 30, true, null));

        assertEquals(true, created.get("payRequiresInvoice"));
    }

    @Test
    void updateClearsPayRequiresInvoiceWhenOmitted() {
        when(supplierMapper.selectById(1L)).thenReturn(supplier(1L, "SUP0001", "华东数码供应链", 1));
        when(supplierMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(supplierMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(supplierMapper.countSkuBySupplier()).thenReturn(List.of());

        Map<String, Object> updated = service.update(1L,
                new SupplierRequest.Update("华东数码供应链", null, null, null, 30, null, null));

        // 表单没勾 = 关：落到库里是 0，页面读出来是 false
        assertEquals(false, updated.get("payRequiresInvoice"));
    }

    private static Supplier supplier(Long id, String code, String name, int status) {
        Supplier supplier = new Supplier();
        supplier.setId(id);
        supplier.setCode(code);
        supplier.setName(name);
        supplier.setStatus(status);
        supplier.setTenantId(0L);
        return supplier;
    }
}
