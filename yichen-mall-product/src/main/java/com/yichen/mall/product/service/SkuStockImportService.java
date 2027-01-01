package com.yichen.mall.product.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.audit.AuditAction;
import com.yichen.mall.framework.audit.AuditContext;
import com.yichen.mall.framework.audit.OperModules;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.product.dto.SkuStockRequest;
import com.yichen.mall.product.dto.StockImportReport;
import com.yichen.mall.product.dto.StockImportResult;
import com.yichen.mall.product.dto.StockImportRow;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * SKU 库存批量调整（M44-3）：导出当前库存 → 改表 → 预览「当前 → 目标」→ 整批执行。
 *
 * <p>执行逐条走 {@link SkuStockService#adjust}，沿用 SET/DELTA 语义与 ADJUST 流水，不另开写库路径。
 * 任一行不可执行即整批拒绝，避免「表里 20 行、系统只成 13 行」。
 */
@Service
public class SkuStockImportService {

    private static final byte[] BOM = CsvCodec.BOM.getBytes(StandardCharsets.UTF_8);
    private static final String C_SKU_NO = "skuNo";
    private static final String C_MODE = "mode";
    private static final String C_VALUE = "value";
    private static final List<String> HEADERS = List.of(C_SKU_NO, C_MODE, C_VALUE);
    private static final List<String> EXPORT_HEADERS =
            List.of("skuNo", "spuNo", "spuName", "skuName", "price", "stock", "lockedStock", "status");
    private static final List<String> REQUIRED = List.of(C_SKU_NO, C_MODE, C_VALUE);
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_ROWS = 500;

    private final CsvCodec csvCodec;
    private final SkuMapper skuMapper;
    private final SpuMapper spuMapper;
    private final SpuNoService spuNoService;
    private final SkuStockService skuStockService;

    public SkuStockImportService(CsvCodec csvCodec, SkuMapper skuMapper, SpuMapper spuMapper,
                                 SpuNoService spuNoService, SkuStockService skuStockService) {
        this.csvCodec = csvCodec;
        this.skuMapper = skuMapper;
        this.spuMapper = spuMapper;
        this.spuNoService = spuNoService;
        this.skuStockService = skuStockService;
    }

    /** 导入模板：表头 + 2 行示例（示例编码换成自己导出的真实编码即可）。 */
    public byte[] templateCsv() {
        List<List<String>> rows = new ArrayList<>();
        rows.add(HEADERS);
        rows.add(List.of("SP000100-1000", SkuStockRequest.MODE_DELTA, "20"));
        rows.add(List.of("SP000100-1001", SkuStockRequest.MODE_SET, "35"));
        return withBom(csvCodec.build(rows));
    }

    /** 导出当前库存：`skuNo,spuNo,spuName,skuName,price,stock,lockedStock,status`。 */
    public byte[] exportCsv(Long spuId, String keyword) {
        LambdaQueryWrapper<Sku> wrapper = new LambdaQueryWrapper<>();
        if (spuId != null) {
            wrapper.eq(Sku::getSpuId, spuId);
        }
        applyKeyword(wrapper, keyword);
        wrapper.orderByAsc(Sku::getSpuId).orderByAsc(Sku::getId);
        List<Sku> skus = skuMapper.selectList(wrapper);

        Map<Long, Spu> spuById = new HashMap<>();
        if (!skus.isEmpty()) {
            List<Long> spuIds = skus.stream().map(Sku::getSpuId).distinct().toList();
            for (Spu spu : spuMapper.selectBatchIds(spuIds)) {
                spuById.put(spu.getId(), spu);
            }
        }

        List<List<String>> rows = new ArrayList<>();
        rows.add(EXPORT_HEADERS);
        for (Sku sku : skus) {
            Spu spu = spuById.get(sku.getSpuId());
            rows.add(List.of(
                    nz(sku.getSkuNo()),
                    spu == null ? "" : nz(spu.getSpuNo()),
                    spu == null ? "" : nz(spu.getName()),
                    nz(sku.getName()),
                    sku.getPrice() == null ? "" : sku.getPrice().toPlainString(),
                    String.valueOf(sku.getStock() == null ? 0 : sku.getStock()),
                    String.valueOf(sku.getLockedStock() == null ? 0 : sku.getLockedStock()),
                    String.valueOf(sku.getStatus() == null ? 0 : sku.getStatus())));
        }
        return withBom(csvCodec.build(rows));
    }

    /** 导出文件名：`skus-yyyyMMdd-HHmm.csv`。 */
    public String exportFileName() {
        return CsvDownload.stamped("skus");
    }

    /** 预览：只校验不落库，逐行给「当前 → 目标」。 */
    public StockImportReport preview(byte[] content) {
        return analyze(content).report;
    }

    /**
     * 执行：逐行调 {@link SkuStockService#adjust}，任一行失败整批回滚。
     *
     * <p>M89 打点：整批只落一条 {@code stock.import}（循环外层 {@code beginAggregate()}，
     * 内层 {@code stock.adjust} 被抑制），否则一次 3 行导入会产出 4 条审计、还看不出是一批。
     */
    @AuditAction(module = OperModules.STOCK, action = "stock.import", name = "批量调库存", targetType = "sku")
    @Transactional(rollbackFor = Exception.class)
    public StockImportResult execute(byte[] content) {
        Plan plan = analyze(content);
        if (plan.report.getInvalid() > 0) {
            StockImportRow first = plan.report.getRows().stream()
                    .filter(row -> !row.isValid()).findFirst().orElse(null);
            String detail = first == null ? "" : "（第 " + first.getLine() + " 行：" + first.getMessage() + "）";
            throw new BizException("导入失败：有 " + plan.report.getInvalid() + " 行不可执行" + detail);
        }
        StockImportResult result = new StockImportResult();
        int net = 0;
        AuditContext.beginAggregate();
        try {
            for (Line line : plan.lines) {
                SkuStockRequest request = new SkuStockRequest();
                request.setMode(line.row.getMode());
                request.setValue(line.row.getValue());
                skuStockService.adjust(line.skuId, request);
                net += line.row.getStockAfter() - line.row.getStockBefore();
                result.setAdjusted(result.getAdjusted() + 1);
            }
        } finally {
            AuditContext.endAggregate();
        }
        result.setNetChange(net);
        AuditContext.summary("批量调库存 " + result.getAdjusted() + " 行，净变化 "
                + (net > 0 ? "+" + net : String.valueOf(net)) + " 件");
        AuditContext.detail("adjusted", result.getAdjusted());
        AuditContext.detail("netChange", net);
        return result;
    }

    // ---------------------------------------------------------------- 内部

    private void applyKeyword(LambdaQueryWrapper<Sku> wrapper, String keyword) {
        String kw = trimToNull(keyword);
        if (kw == null) {
            return;
        }
        String part = kw.length() > 32 ? kw.substring(0, 32) : kw;
        List<Long> spuIds = spuMapper.selectList(new LambdaQueryWrapper<Spu>()
                        .like(Spu::getName, part).select(Spu::getId)).stream()
                .map(Spu::getId).toList();
        wrapper.and(w -> {
            w.like(Sku::getSkuNo, part).or().like(Sku::getName, part);
            if (!spuIds.isEmpty()) {
                w.or().in(Sku::getSpuId, spuIds);
            }
        });
    }

    private Plan analyze(byte[] content) {
        if (content == null || content.length == 0) {
            throw new BizException("请上传 CSV 文件");
        }
        if (content.length > MAX_BYTES) {
            throw new BizException("文件不能超过 2MB，请分批导入");
        }
        List<List<String>> rows = csvCodec.parse(new String(content, StandardCharsets.UTF_8));
        if (rows.isEmpty()) {
            throw new BizException("文件内容为空");
        }
        Map<String, Integer> index = headerIndex(rows.get(0));
        List<List<String>> dataRows = rows.subList(1, rows.size());
        if (dataRows.size() > MAX_ROWS) {
            throw new BizException("单次最多导入 " + MAX_ROWS + " 行，请分批导入");
        }
        Plan plan = new Plan();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < dataRows.size(); i++) {
            int line = i + 2;
            List<String> cells = dataRows.get(i);
            String skuNo = cell(cells, index, C_SKU_NO);
            String mode = cell(cells, index, C_MODE);
            String value = cell(cells, index, C_VALUE);
            if (skuNo == null && mode == null && value == null) {
                continue;
            }
            readLine(plan, line, skuNo, mode, value, seen);
        }
        return plan;
    }

    private Map<String, Integer> headerIndex(List<String> headerRow) {
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < headerRow.size(); i++) {
            String name = headerRow.get(i) == null ? "" : headerRow.get(i).trim();
            if (!name.isEmpty()) {
                index.putIfAbsent(name.toLowerCase(Locale.ROOT), i);
            }
        }
        List<String> missing = REQUIRED.stream().filter(h -> !index.containsKey(h.toLowerCase(Locale.ROOT))).toList();
        if (!missing.isEmpty()) {
            throw new BizException("缺少必需列：" + String.join("、", missing) + "，请使用导入模板");
        }
        return index;
    }

    private void readLine(Plan plan, int line, String skuNoRaw, String modeRaw, String valueRaw, Set<String> seen) {
        StockImportRow row = new StockImportRow();
        row.setLine(line);
        row.setMode(modeRaw);
        row.setValue(null);
        plan.report.add(row);
        String skuNo = skuNoRaw == null ? null : skuNoRaw.toUpperCase(Locale.ROOT);
        row.setSkuNo(skuNo);
        if (skuNo == null) {
            fail(row, "规格编码不能为空");
            return;
        }
        if (!seen.add(skuNo)) {
            fail(row, "规格编码在本文件中重复出现：" + skuNo);
            return;
        }
        Sku sku = spuNoService.findSkuByNo(skuNo);
        if (sku == null) {
            fail(row, "规格编码不存在：" + skuNo);
            return;
        }
        row.setSkuName(sku.getName());
        Spu spu = spuMapper.selectById(sku.getSpuId());
        if (spu != null) {
            row.setSpuNo(spu.getSpuNo());
        }
        int before = sku.getStock() == null ? 0 : sku.getStock();
        row.setStockBefore(before);
        String mode = modeRaw == null ? null : modeRaw.toUpperCase(Locale.ROOT);
        row.setMode(mode);
        if (!SkuStockRequest.MODE_SET.equals(mode) && !SkuStockRequest.MODE_DELTA.equals(mode)) {
            fail(row, "调整方式只能是 SET 或 DELTA");
            return;
        }
        Integer value = parseInt(valueRaw);
        if (value == null) {
            fail(row, "调整值必须是整数");
            return;
        }
        row.setValue(value);
        if (SkuStockRequest.MODE_SET.equals(mode) && value < 0) {
            fail(row, "SET 的库存不能为负数");
            return;
        }
        int after = SkuStockRequest.MODE_SET.equals(mode) ? value : before + value;
        row.setStockAfter(after);
        if (after < 0) {
            fail(row, "库存不足：当前 " + before + "，按 " + mode + " " + value + " 会变 " + after);
            return;
        }
        row.setValid(true);
        plan.lines.add(new Line(row, sku.getId()));
    }

    private void fail(StockImportRow row, String message) {
        row.setValid(false);
        row.setStockAfter(null);
        row.setMessage(message);
    }

    private static String cell(List<String> cells, Map<String, Integer> index, String name) {
        Integer at = index.get(name.toLowerCase(Locale.ROOT));
        if (at == null || at >= cells.size()) {
            return null;
        }
        String raw = cells.get(at);
        String value = raw == null ? "" : raw.trim();
        return value.isEmpty() ? null : value;
    }

    private static Integer parseInt(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Integer.valueOf(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        return value.isEmpty() ? null : value;
    }

    private static byte[] withBom(String text) {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[BOM.length + body.length];
        System.arraycopy(BOM, 0, out, 0, BOM.length);
        System.arraycopy(body, 0, out, BOM.length, body.length);
        return out;
    }

    /** 校验结果 + 可执行的（行结果, SKU id）。 */
    private static final class Plan {
        private final StockImportReport report = new StockImportReport();
        private final List<Line> lines = new ArrayList<>();
    }

    private record Line(StockImportRow row, Long skuId) {
    }
}
