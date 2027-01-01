package com.yichen.mall.product.service;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.audit.AuditAction;
import com.yichen.mall.framework.audit.AuditContext;
import com.yichen.mall.framework.audit.OperModules;
import com.yichen.mall.product.dto.SkuStockRequest;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.enums.StockLogType;
import com.yichen.mall.product.mapper.SkuMapper;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * SKU 可用库存调整。
 *
 * <p>只改 {@code stock}，不动 {@code locked_stock}：已锁定在途的货不属于可售库存。
 * 增减走条件 UPDATE 原子执行，避免与下单/取消回补并发时丢失更新或扣成负数。
 */
@Service
public class SkuStockService {

    private final SkuMapper skuMapper;
    private final StockLogService stockLogService;

    public SkuStockService(SkuMapper skuMapper, StockLogService stockLogService) {
        this.skuMapper = skuMapper;
        this.stockLogService = stockLogService;
    }

    /**
     * 单条调库存。
     *
     * <p>M89 打点：动库存必须留痕（含改前值）。批量调库存走 {@code StockImportService}，
     * 它在循环外层 {@code AuditContext.beginAggregate()}，本方法逐行调用时不会各记一行——
     * 批量只落一条 {@code stock.import}。盘点入账走 {@link #countAdjust}，不在这里重复留痕。
     */
    @AuditAction(module = OperModules.STOCK, action = "stock.adjust", name = "调库存", targetType = "sku")
    public Map<String, Object> adjust(Long skuId, SkuStockRequest request) {
        Sku sku = skuMapper.selectById(skuId);
        if (sku == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "SKU 不存在");
        }
        int stockBefore = sku.getStock() == null ? 0 : sku.getStock();
        boolean setMode = SkuStockRequest.MODE_SET.equals(request.getMode());
        int value = request.getValue();
        if (setMode && value < 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "库存不能为负数");
        }
        int affected = setMode
                ? skuMapper.setStock(skuId, value)
                : skuMapper.adjustStock(skuId, value);
        if (affected == 0) {
            Sku latest = skuMapper.selectById(skuId);
            int current = latest == null || latest.getStock() == null ? 0 : latest.getStock();
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "库存不足，当前可用 " + current);
        }
        Sku latest = skuMapper.selectById(skuId);
        int stockAfterValue = latest == null || latest.getStock() == null ? 0 : latest.getStock();
        int delta = stockAfterValue - stockBefore;
        stockLogService.record(skuId, StockLogType.ADJUST, delta, 0, null, "admin",
                (setMode ? "盘点覆盖为 " : "增减 ") + value);
        AuditContext.summary("把「" + sku.getSkuNo() + "」库存从 " + stockBefore + " 调成 " + stockAfterValue
                + (setMode ? "（覆盖）" : "（DELTA " + (value >= 0 ? "+" + value : String.valueOf(value)) + "）"));
        AuditContext.target(skuId, sku.getSkuNo());
        AuditContext.detail("mode", setMode ? "SET" : "DELTA");
        AuditContext.detail("value", value);
        AuditContext.detail("stockBefore", stockBefore);
        AuditContext.detail("stockAfter", stockAfterValue);
        Map<String, Object> result = new HashMap<>();
        result.put("id", skuId);
        result.put("stock", latest == null ? null : latest.getStock());
        result.put("lockedStock", latest == null ? null : latest.getLockedStock());
        return result;
    }

    /**
     * 采购入库（M56）：补货单登记到货时调用，可用库存 +qty 并写 {@link StockLogType#PURCHASE_IN} 流水。
     *
     * <p>只加不减：数量由调用方按「剩余可到」校验过，这里只守 {@code qty > 0} 与 SKU 存在。
     * 错数不在这里冲销，走管理端批量调库存（留人工调整流水）。
     *
     * @param skuId   SKU
     * @param qty     入库件数（>0）
     * @param orderNo 补货单号（流水关联号）
     * @param operator 操作人
     * @param remark  备注（到货单号）
     * @return 入库后的可用库存
     */
    public int receive(Long skuId, int qty, String orderNo, String operator, String remark) {
        if (qty <= 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "入库件数必须大于 0");
        }
        Sku sku = skuMapper.selectById(skuId);
        if (sku == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "SKU 不存在");
        }
        int affected = skuMapper.adjustStock(skuId, qty);
        if (affected == 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "SKU 不存在或已删除，无法入库");
        }
        stockLogService.record(skuId, StockLogType.PURCHASE_IN, qty, 0, orderNo, operator, remark);
        Sku latest = skuMapper.selectById(skuId);
        return latest == null || latest.getStock() == null ? 0 : latest.getStock();
    }

    /**
     * 盘点调整（M62）：按<b>差异量</b>增减可用库存，并写 {@link StockLogType#STOCKTAKE} 流水。
     *
     * <p>为什么是差异量而不是「SET 到实盘」：账面 {@code book_qty} 是生成盘点单时的快照，
     * 从快照到确认之间可能有正常出库/入库，直接覆盖会把这段时间的真实变动吞掉；
     * 而「实盘 − 账面」只搬运盘出来的偏差，期间的正经流水都保留。
     *
     * <p>与 {@link #adjust} 共用 {@code pms_sku} 的条件原子更新（{@code stock + delta >= 0}），
     * 但流水类型与文案不同：盘点调整要在流水里能和人工调整分开看。
     *
     * @param skuId        SKU
     * @param delta        差异量（实盘 − 账面，正负都可能有；0 由调用方先行跳过）
     * @param stocktakeNo  盘点单号（流水关联号）
     * @param operator     操作人
     * @param remark       差异原因
     * @throws BizException 调整后库存为负（并发下被别的单先扣掉了）
     */
    public void countAdjust(Long skuId, int delta, String stocktakeNo, String operator, String remark) {
        if (delta == 0) {
            return;
        }
        Sku sku = skuId == null ? null : skuMapper.selectById(skuId);
        if (sku == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "SKU 不存在");
        }
        int affected = skuMapper.adjustStock(skuId, delta);
        if (affected == 0) {
            Sku latest = skuMapper.selectById(skuId);
            int current = latest == null || latest.getStock() == null ? 0 : latest.getStock();
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "盘亏调整失败，当前可用 " + current + " 件");
        }
        stockLogService.record(skuId, StockLogType.STOCKTAKE, delta, 0, stocktakeNo, operator, remark);
    }
}
