package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.product.dto.SupplierRequest;
import com.yichen.mall.product.entity.Supplier;
import com.yichen.mall.product.mapper.SupplierMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 供应商主数据（M57）。
 *
 * <p>四条口径：
 * <ol>
 *   <li>供应商是主数据：补货单生成时把<b>当时的名称</b>快照进单头，改名不回刷历史单；</li>
 *   <li>只启停不删除——删行会让历史补货单出现空引用（同 M28 售后原因）；</li>
 *   <li>编码由 {@link SupplierNoService} 唯一实现，创建后不可改；</li>
 *   <li>同店重名校验在这里现查（项目惯例：不建带 {@code deleted} 的唯一索引）。</li>
 * </ol>
 */
@Service
public class SupplierService {

    private static final long DEFAULT_PAGE_SIZE = 10;

    /** 默认账期天数（与 V48 列默认值一致）。 */
    private static final int DEFAULT_PAYMENT_DAYS = 30;

    private final SupplierMapper supplierMapper;
    private final SupplierNoService supplierNoService;

    public SupplierService(SupplierMapper supplierMapper, SupplierNoService supplierNoService) {
        this.supplierMapper = supplierMapper;
        this.supplierNoService = supplierNoService;
    }

    /** 管理端列表：keyword 同时匹配编码 / 名称 / 联系人，每行带关联 SKU 数。 */
    public PageResult<Map<String, Object>> page(String keyword, Integer status, long pageNo, long pageSize) {
        String kw = trimToNull(keyword);
        LambdaQueryWrapper<Supplier> wrapper = new LambdaQueryWrapper<Supplier>()
                .eq(status != null, Supplier::getStatus, normalizeStatus(status))
                .and(kw != null, w -> w.like(Supplier::getCode, kw)
                        .or().like(Supplier::getName, kw)
                        .or().like(Supplier::getContact, kw))
                .orderByAsc(Supplier::getId);
        Page<Supplier> page = supplierMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)), wrapper);
        Map<Long, Long> counts = skuCounts();
        List<Map<String, Object>> records = new ArrayList<>();
        for (Supplier supplier : page.getRecords()) {
            records.add(toMap(supplier, counts.getOrDefault(supplier.getId(), 0L)));
        }
        return PageResult.of(page.getTotal(), records);
    }

    /** 新建：编码留空按 id 生成；编码与名称都要同店唯一。 */
    @Transactional
    public Map<String, Object> create(SupplierRequest.Create request) {
        String code = supplierNoService.normalize(request.code());
        assertCodeAvailable(code, null);
        String name = request.name().trim();
        assertNameAvailable(name, null);

        Supplier supplier = new Supplier();
        supplier.setTenantId(TenantContext.getTenantId());
        supplier.setCode(code);
        supplier.setName(name);
        supplier.setContact(trimToNull(request.contact()));
        supplier.setPhone(trimToNull(request.phone()));
        supplier.setAddress(trimToNull(request.address()));
        supplier.setStatus(Supplier.ENABLED);
        supplier.setPaymentDays(normalizePaymentDays(request.paymentDays()));
        supplier.setPayRequiresInvoice(normalizePayRequiresInvoice(request.payRequiresInvoice()));
        supplier.setRemark(trimToNull(request.remark()));
        supplierMapper.insert(supplier);
        supplierNoService.ensureCode(supplier);
        return toMap(require(supplier.getId()), 0L);
    }

    /** 编辑：编码不可改；可空字段清空要走 {@code set()}，{@code updateById} 会跳过 null。 */
    @Transactional
    public Map<String, Object> update(Long id, SupplierRequest.Update request) {
        Supplier existing = require(id);
        String name = request.name().trim();
        assertNameAvailable(name, id);

        supplierMapper.update(null, new LambdaUpdateWrapper<Supplier>()
                .eq(Supplier::getId, id)
                .set(Supplier::getName, name)
                .set(Supplier::getContact, trimToNull(request.contact()))
                .set(Supplier::getPhone, trimToNull(request.phone()))
                .set(Supplier::getAddress, trimToNull(request.address()))
                .set(Supplier::getPaymentDays, normalizePaymentDays(request.paymentDays()))
                .set(Supplier::getPayRequiresInvoice, normalizePayRequiresInvoice(request.payRequiresInvoice()))
                .set(Supplier::getRemark, trimToNull(request.remark())));
        return toMap(require(existing.getId()), skuCounts().getOrDefault(id, 0L));
    }

    /** 启停：停用后补货预览给提示，但**不阻断**生成（货还得补，只是该找备用供应商）。 */
    @Transactional
    public void updateStatus(Long id, int enabled) {
        require(id);
        int rows = supplierMapper.update(null, new LambdaUpdateWrapper<Supplier>()
                .eq(Supplier::getId, id)
                .set(Supplier::getStatus, enabled == Supplier.ENABLED ? Supplier.ENABLED : Supplier.DISABLED));
        if (rows == 0) {
            throw new BizException("供应商不存在，请刷新后重试");
        }
    }

    /** 取供应商，不存在报中文业务错误（内部调用与接口共用一份）。 */
    public Supplier require(Long id) {
        Supplier supplier = id == null ? null : supplierMapper.selectById(id);
        if (supplier == null) {
            throw new BizException("供应商不存在，请刷新后重试");
        }
        return supplier;
    }

    /**
     * 校验 SKU 要挂的供应商存在；{@code null} 直接放行（未指定供应商）。
     * 停用的供应商也允许挂（历史保留 + 允许编辑时不动）。
     */
    public Long normalizeSkuSupplier(Long supplierId) {
        if (supplierId == null) {
            return null;
        }
        require(supplierId);
        return supplierId;
    }

    /** 按 id 批量取供应商（一次 IN，返回 id → 实体），空集合返回空 Map。 */
    public Map<Long, Supplier> byIds(Collection<Long> ids) {
        Map<Long, Supplier> map = new HashMap<>();
        if (ids == null || ids.isEmpty()) {
            return map;
        }
        for (Supplier supplier : supplierMapper.selectList(new LambdaQueryWrapper<Supplier>()
                .in(Supplier::getId, ids))) {
            map.put(supplier.getId(), supplier);
        }
        return map;
    }

    private Map<Long, Long> skuCounts() {
        Map<Long, Long> counts = new HashMap<>();
        for (SupplierMapper.SupplierSkuCount row : supplierMapper.countSkuBySupplier()) {
            counts.put(row.supplierId(), row.skuCount() == null ? 0L : row.skuCount());
        }
        return counts;
    }

    private void assertCodeAvailable(String code, Long excludeId) {
        if (code == null) {
            return;
        }
        if (supplierMapper.selectCount(new LambdaQueryWrapper<Supplier>()
                .eq(Supplier::getCode, code)
                .ne(excludeId != null, Supplier::getId, excludeId)) > 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "供应商编码已存在：" + code);
        }
    }

    private void assertNameAvailable(String name, Long excludeId) {
        if (supplierMapper.selectCount(new LambdaQueryWrapper<Supplier>()
                .eq(Supplier::getName, name)
                .ne(excludeId != null, Supplier::getId, excludeId)) > 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "供应商名称已存在：" + name);
        }
    }

    /**
     * 账期天数（M71）：留空按 30 天默认（与 {@code V48} 的列默认值一致），0 = 现结。
     *
     * <p>改账期只影响<b>之后新增</b>的到货单：到货时会把当时的天数快照进
     * {@code pms_replenish_receipt.payment_days}，历史单不回刷。
     */
    /** 见票付款开关：null（历史/表单未传）视为关闭。 */
    private static int normalizePayRequiresInvoice(Boolean payRequiresInvoice) {
        return Boolean.TRUE.equals(payRequiresInvoice) ? 1 : 0;
    }

    private static int normalizePaymentDays(Integer paymentDays) {
        return paymentDays == null ? DEFAULT_PAYMENT_DAYS : paymentDays;
    }

    private static int normalizeStatus(Integer status) {
        return status != null && status == Supplier.DISABLED ? Supplier.DISABLED : Supplier.ENABLED;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Map<String, Object> toMap(Supplier supplier, Long skuCount) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", supplier.getId());
        map.put("code", supplier.getCode());
        map.put("name", supplier.getName());
        map.put("contact", supplier.getContact());
        map.put("phone", supplier.getPhone());
        map.put("address", supplier.getAddress());
        map.put("status", supplier.getStatus());
        map.put("paymentDays", supplier.getPaymentDays());
        map.put("payRequiresInvoice", supplier.getPayRequiresInvoice() != null && supplier.getPayRequiresInvoice() == 1);
        map.put("remark", supplier.getRemark());
        map.put("skuCount", skuCount);
        map.put("updatedAt", supplier.getUpdatedAt());
        return map;
    }
}
