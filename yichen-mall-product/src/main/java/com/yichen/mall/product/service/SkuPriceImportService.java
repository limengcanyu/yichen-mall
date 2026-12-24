package com.yichen.mall.product.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.PriceImportReport;
import com.yichen.mall.product.dto.PriceImportResult;
import com.yichen.mall.product.dto.PriceImportRow;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SpuMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * SKU 批量改价（M50）：导出 → 只改 price 列 → 预览「当前价 → 目标价」→ 整批执行。
 *
 * <p>导出复用 {@code GET /api/admin/skus/export}（列已含 {@code skuNo} 与 {@code price}，多余列忽略），
 * 不另开导出端点。执行逐条走 {@link SkuPriceService#change}，沿用覆盖语义与同一条改价日志，
 * 任一行不可执行即整批拒绝——避免「表里 20 行、系统只成 13 行」。
 */
@Service
public class SkuPriceImportService {

    private static final String C_SKU_NO = "skuNo";
    private static final String C_PRICE = "price";
    private static final List<String> HEADERS = List.of(C_SKU_NO, C_PRICE);
    private static final List<String> REQUIRED = List.of(C_SKU_NO, C_PRICE);
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_ROWS = 500;

    private final CsvCodec csvCodec;
    private final SpuMapper spuMapper;
    private final SpuNoService spuNoService;
    private final SkuPriceService skuPriceService;

    public SkuPriceImportService(CsvCodec csvCodec, SpuMapper spuMapper, SpuNoService spuNoService,
                                 SkuPriceService skuPriceService) {
        this.csvCodec = csvCodec;
        this.spuMapper = spuMapper;
        this.spuNoService = spuNoService;
        this.skuPriceService = skuPriceService;
    }

    /** 导入模板：表头 + 2 行示例（示例编码换成自己导出的真实编码即可）。 */
    public byte[] templateCsv() {
        List<List<String>> rows = new ArrayList<>();
        rows.add(HEADERS);
        rows.add(List.of("SP000100-1000", "1999.00"));
        rows.add(List.of("SP000100-1001", "2399.00"));
        return withBom(csvCodec.build(rows));
    }

    /** 预览：只校验不落库，逐行给「当前价 → 目标价」。 */
    public PriceImportReport preview(byte[] content) {
        return analyze(content).report;
    }

    /** 执行：逐行调 {@link SkuPriceService#change}，任一行失败整批回滚。 */
    @Transactional(rollbackFor = Exception.class)
    public PriceImportResult execute(byte[] content) {
        Plan plan = analyze(content);
        if (plan.report.getInvalid() > 0) {
            PriceImportRow first = plan.report.getRows().stream()
                    .filter(row -> !row.isValid()).findFirst().orElse(null);
            String detail = first == null ? "" : "（第 " + first.getLine() + " 行：" + first.getMessage() + "）";
            throw new BizException("导入失败：有 " + plan.report.getInvalid() + " 行不可执行" + detail);
        }
        PriceImportResult result = new PriceImportResult();
        for (Line line : plan.lines) {
            SkuPriceService.PriceChange change = skuPriceService.change(line.skuId, line.price);
            result.setAdjusted(result.getAdjusted() + 1);
            int cmp = change.priceAfter().compareTo(change.priceBefore());
            if (cmp > 0) {
                result.setRaised(result.getRaised() + 1);
            } else if (cmp < 0) {
                result.setLowered(result.getLowered() + 1);
            } else {
                result.setUnchanged(result.getUnchanged() + 1);
            }
        }
        return result;
    }

    // ---------------------------------------------------------------- 内部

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
            String price = cell(cells, index, C_PRICE);
            if (skuNo == null && price == null) {
                continue;
            }
            readLine(plan, line, skuNo, price, seen);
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

    private void readLine(Plan plan, int line, String skuNoRaw, String priceRaw, Set<String> seen) {
        PriceImportRow row = new PriceImportRow();
        row.setLine(line);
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
        row.setPriceBefore(sku.getPrice());
        BigDecimal target = parsePrice(priceRaw, row);
        if (target == null) {
            return;
        }
        row.setPriceAfter(target);
        row.setValid(true);
        plan.lines.add(new Line(sku.getId(), target));
    }

    /** 价格校验只有一份规则：逐行复用 {@link SkuPriceService#normalize}，把业务错误转成该行的 message。 */
    private BigDecimal parsePrice(String raw, PriceImportRow row) {
        if (raw == null) {
            fail(row, "价格不能为空");
            return null;
        }
        BigDecimal value;
        try {
            value = new BigDecimal(raw);
        } catch (NumberFormatException e) {
            fail(row, "价格格式不正确：" + raw);
            return null;
        }
        try {
            return SkuPriceService.normalize(value);
        } catch (BizException e) {
            fail(row, e.getMessage());
            return null;
        }
    }

    private void fail(PriceImportRow row, String message) {
        row.setValid(false);
        row.setPriceAfter(null);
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

    private static byte[] withBom(String text) {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        byte[] bom = CsvCodec.BOM.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, out, 0, bom.length);
        System.arraycopy(body, 0, out, bom.length, body.length);
        return out;
    }

    /** 校验结果 + 可执行的（SKU id, 目标价）。 */
    private static final class Plan {
        private final PriceImportReport report = new PriceImportReport();
        private final List<Line> lines = new ArrayList<>();
    }

    private record Line(Long skuId, BigDecimal price) {
    }
}
