package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.product.dto.ImportIssue;
import com.yichen.mall.product.dto.ImportReport;
import com.yichen.mall.product.dto.ImportResult;
import com.yichen.mall.product.entity.Category;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.CategoryMapper;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 商品 CSV 批量导入导出（M44）。
 *
 * <p>一行一个 SKU；SPU 级字段只在「该商品的第一行」填写，后续行留空表示同上一行。三条硬规则：
 *
 * <ol>
 *   <li><b>预览必过才可执行</b>：{@link #preview} 与 {@link #execute} 共用同一份分析结果，有错误整批拒绝；</li>
 *   <li><b>导入不动已有 SKU 的库存</b>：这是 {@code SpuUpdateRequest} 铁律的延续，导入体积更大更不能破，
 *       填了也只给 warning 并记入 {@code skippedStockCells}；</li>
 *   <li><b>创建后不可改码</b>：更新商品不读 CSV 里的编码去改行，编码只用来定位。</li>
 * </ol>
 *
 * <p>只输出「新建/更新」两种语义，不做删除：CSV 里少一行绝不等于删商品。
 */
@Service
public class SpuImportService {

    /** 上传上限：2MB（约 3 万行纯文本，远超 500 行的业务上限，先挡大的垃圾请求）。 */
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    /** 单批数据行上限。 */
    private static final int MAX_ROWS = 500;

    private static final int MAX_SKUS_PER_SPU = 50;
    private static final int MAX_NAME_LENGTH = 64;
    private static final int MAX_SUBTITLE_LENGTH = 120;
    private static final int MAX_KEYWORD_LENGTH = 32;
    private static final int PRICE_SCALE = 2;

    private static final String C_SPU_NO = "spuNo";
    private static final String C_SPU_NAME = "spuName";
    private static final String C_SUBTITLE = "subTitle";
    private static final String C_CATEGORY = "categoryId";
    private static final String C_MAIN_IMAGE = "mainImage";
    private static final String C_SPU_STATUS = "spuStatus";
    private static final String C_SKU_NO = "skuNo";
    private static final String C_SKU_NAME = "skuName";
    private static final String C_PRICE = "price";
    private static final String C_STOCK = "stock";
    private static final String C_SKU_STATUS = "skuStatus";

    /** 表头顺序即导出顺序；导入时按列名定位，顺序不限、多余列忽略。 */
    private static final List<String> HEADERS = List.of(C_SPU_NO, C_SPU_NAME, C_SUBTITLE, C_CATEGORY,
            C_MAIN_IMAGE, C_SPU_STATUS, C_SKU_NO, C_SKU_NAME, C_PRICE, C_STOCK, C_SKU_STATUS);

    /** 必填列：缺任何一列都无法解析，直接拒绝。 */
    private static final List<String> REQUIRED_HEADERS = List.of(C_SPU_NAME, C_SKU_NAME, C_PRICE);

    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");

    private final CsvCodec csvCodec;
    private final SpuMapper spuMapper;
    private final SkuMapper skuMapper;
    private final CategoryMapper categoryMapper;
    private final SpuNoService spuNoService;

    public SpuImportService(CsvCodec csvCodec, SpuMapper spuMapper, SkuMapper skuMapper,
                            CategoryMapper categoryMapper, SpuNoService spuNoService) {
        this.csvCodec = csvCodec;
        this.spuMapper = spuMapper;
        this.skuMapper = skuMapper;
        this.categoryMapper = categoryMapper;
        this.spuNoService = spuNoService;
    }

    /** 导入模板：表头 + 2 行「新建商品」示例（改分类与名称即可直接导入）。 */
    public byte[] templateCsv() {
        List<List<String>> rows = new ArrayList<>();
        rows.add(HEADERS);
        rows.add(List.of("", "云岭手冲咖啡壶", "1.2L 玻璃内胆", "3", "", "1", "", "标准款", "129.00", "50", "1"));
        rows.add(List.of("", "", "", "", "", "", "", "滤纸套装款", "159.00", "30", "1"));
        return withBom(csvCodec.build(rows));
    }

    /**
     * 导出商品（一行一个 SKU）。筛选条件与列表一致：名称/副标题模糊、分类精确、上下架精确。
     *
     * <p>没有 SKU 的商品也会占一行（SKU 列留空），导入时这种行被理解为「只改商品主信息」，
     * 保证「导出 → 改 → 导入」能闭环。
     */
    public byte[] exportCsv(String spuNo, String keyword, Long categoryId, Integer status) {
        LambdaQueryWrapper<Spu> wrapper = new LambdaQueryWrapper<>();
        String no = trimToNull(spuNo);
        if (no != null) {
            wrapper.eq(Spu::getSpuNo, no.toUpperCase(Locale.ROOT));
        }
        if (categoryId != null) {
            wrapper.eq(Spu::getCategoryId, categoryId);
        }
        if (status != null) {
            wrapper.eq(Spu::getStatus, status);
        }
        String kw = trimToNull(keyword);
        if (kw != null) {
            String keywordPart = kw.length() > MAX_KEYWORD_LENGTH ? kw.substring(0, MAX_KEYWORD_LENGTH) : kw;
            wrapper.and(w -> w.like(Spu::getName, keywordPart).or().like(Spu::getSubTitle, keywordPart));
        }
        wrapper.orderByAsc(Spu::getId);
        List<Spu> spus = spuMapper.selectList(wrapper);

        Map<Long, List<Sku>> skusBySpu = new HashMap<>();
        if (!spus.isEmpty()) {
            List<Long> spuIds = spus.stream().map(Spu::getId).toList();
            List<Sku> skus = skuMapper.selectList(new LambdaQueryWrapper<Sku>()
                    .in(Sku::getSpuId, spuIds).orderByAsc(Sku::getId));
            for (Sku sku : skus) {
                skusBySpu.computeIfAbsent(sku.getSpuId(), k -> new ArrayList<>()).add(sku);
            }
        }

        List<List<String>> rows = new ArrayList<>();
        rows.add(HEADERS);
        for (Spu spu : spus) {
            List<Sku> skus = skusBySpu.getOrDefault(spu.getId(), List.of());
            boolean first = true;
            for (Sku sku : skus) {
                rows.add(rowOf(first ? spu : null, sku));
                first = false;
            }
            if (first) {
                rows.add(rowOf(spu, null));
            }
        }
        return withBom(csvCodec.build(rows));
    }

    /** 导出文件名：`spus-20261223-1015.csv`。 */
    public String exportFileName() {
        return "spus-" + LocalDateTime.now().format(FILE_STAMP) + ".csv";
    }

    /** 预检：只解析与校验，不落库。 */
    public ImportReport preview(byte[] bytes) {
        return analyze(bytes).report;
    }

    /** 执行导入：先整体校验，有任何错误整批拒绝；落库全程一个事务。 */
    @Transactional(rollbackFor = Exception.class)
    public ImportResult execute(byte[] bytes) {
        Plan plan = analyze(bytes);
        if (!plan.report.getErrors().isEmpty()) {
            ImportIssue first = plan.report.getErrors().get(0);
            throw new BizException("导入失败：第 " + first.getLine() + " 行「" + first.getField() + "」"
                    + first.getMessage());
        }
        return apply(plan);
    }

    // ---------------------------------------------------------------- 分析

    private Plan analyze(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new BizException("请选择要导入的 CSV 文件");
        }
        if (bytes.length > MAX_BYTES) {
            throw new BizException("文件不能超过 2MB");
        }
        List<List<String>> rows = csvCodec.parse(new String(bytes, StandardCharsets.UTF_8));
        if (rows.isEmpty()) {
            throw new BizException("文件是空的，请先下载模板");
        }
        Map<String, Integer> columnIndex = headerIndex(rows.get(0));
        List<List<String>> dataRows = rows.subList(1, rows.size());
        if (dataRows.size() > MAX_ROWS) {
            throw new BizException("单次最多导入 " + MAX_ROWS + " 行，当前 " + dataRows.size() + " 行");
        }

        Plan plan = new Plan();
        plan.report.setTotal(dataRows.size());
        Map<Long, Category> categories = loadCategories(dataRows, columnIndex);
        Set<String> seenSpuNos = new HashSet<>();
        Group current = null;
        for (int i = 0; i < dataRows.size(); i++) {
            int line = i + 2;
            RowReader row = new RowReader(dataRows.get(i), columnIndex);
            String spuNo = row.get(C_SPU_NO);
            String spuName = row.get(C_SPU_NAME);
            if (spuNo != null || spuName != null) {
                current = startGroup(plan, row, line, spuNo, categories, seenSpuNos);
                plan.groups.add(current);
            } else if (current == null) {
                plan.report.addError(line, C_SPU_NO, "第一行必须填写商品名称（新建）或商品编码（更新）");
                continue;
            }
            if (!current.broken) {
                readSku(plan, current, row, line);
            }
        }
        for (Group group : plan.groups) {
            if (group.existing == null && group.skus.size() > MAX_SKUS_PER_SPU) {
                plan.report.addError(group.line, C_SKU_NAME,
                        "单个商品的规格数不能超过 " + MAX_SKUS_PER_SPU + " 个，当前 " + group.skus.size() + " 个");
                group.skuBroken = true;
            }
        }
        finishCounting(plan);
        return plan;
    }

    private Map<String, Integer> headerIndex(List<String> headerRow) {
        Map<String, Integer> index = new LinkedHashMap<>();
        for (int i = 0; i < headerRow.size(); i++) {
            String name = headerRow.get(i) == null ? "" : headerRow.get(i).trim();
            if (!name.isEmpty()) {
                index.putIfAbsent(name.toLowerCase(Locale.ROOT), i);
            }
        }
        List<String> missing = REQUIRED_HEADERS.stream().filter(h -> !index.containsKey(h.toLowerCase(Locale.ROOT)))
                .toList();
        if (!missing.isEmpty()) {
            throw new BizException("缺少必需列：" + String.join("、", missing) + "，请使用导入模板");
        }
        return index;
    }

    private Map<Long, Category> loadCategories(List<List<String>> dataRows, Map<String, Integer> columnIndex) {
        Set<Long> ids = new HashSet<>();
        for (List<String> row : dataRows) {
            String raw = new RowReader(row, columnIndex).get(C_CATEGORY);
            if (raw != null) {
                try {
                    ids.add(Long.valueOf(raw));
                } catch (NumberFormatException ignore) {
                    // 非法数字交给逐行校验报错，这里只是收集候选
                }
            }
        }
        Map<Long, Category> result = new HashMap<>();
        if (!ids.isEmpty()) {
            for (Category category : categoryMapper.selectBatchIds(ids)) {
                result.put(category.getId(), category);
            }
        }
        return result;
    }

    private Group startGroup(Plan plan, RowReader row, int line, String spuNo, Map<Long, Category> categories,
                             Set<String> seenSpuNos) {
        Group group = new Group();
        group.line = line;
        group.spuNo = spuNo;
        if (spuNo != null) {
            if (!seenSpuNos.add(spuNo)) {
                fail(plan, group, line, C_SPU_NO, "商品编码在本文件中重复出现："
                        + spuNo + "（同一商品的多行请留空续行）");
                return group;
            }
            Spu existing = spuNoService.findByNo(spuNo);
            if (existing == null) {
                fail(plan, group, line, C_SPU_NO, "商品编码不存在：" + spuNo);
                return group;
            }
            group.existing = existing;
        } else {
            group.name = requireSpuText(plan, group, line, C_SPU_NAME, row.get(C_SPU_NAME), MAX_NAME_LENGTH);
            if (group.name == null) {
                return group;
            }
        }
        if (row.get(C_SPU_NAME) != null && group.existing != null) {
            group.name = requireSpuText(plan, group, line, C_SPU_NAME, row.get(C_SPU_NAME), MAX_NAME_LENGTH);
        }
        group.subTitle = optionalText(plan, group, line, C_SUBTITLE, row.get(C_SUBTITLE), MAX_SUBTITLE_LENGTH);
        group.mainImage = row.get(C_MAIN_IMAGE);
        String categoryRaw = row.get(C_CATEGORY);
        if (categoryRaw != null) {
            Long categoryId = parseLong(plan, group, line, C_CATEGORY, categoryRaw);
            if (categoryId != null) {
                if (!categories.containsKey(categoryId)) {
                    fail(plan, group, line, C_CATEGORY, "分类不存在：" + categoryId);
                } else {
                    group.categoryId = categoryId;
                }
            }
        } else if (group.existing == null) {
            fail(plan, group, line, C_CATEGORY, "新建商品必须填写分类ID");
        }
        group.status = parseSpuStatus(plan, group, line, C_SPU_STATUS, row.get(C_SPU_STATUS));
        return group;
    }

    private void readSku(Plan plan, Group group, RowReader row, int line) {
        String skuNo = row.get(C_SKU_NO);
        String skuNameRaw = row.get(C_SKU_NAME);
        String priceRaw = row.get(C_PRICE);
        boolean blankRow = skuNo == null && skuNameRaw == null && priceRaw == null;
        if (blankRow) {
            if (group.existing == null) {
                plan.report.addError(line, C_SKU_NAME, "新建商品至少要有一个规格（规格名称与价格必填）");
                group.skuBroken = true;
            }
            return;
        }
        SkuLine sku = new SkuLine();
        sku.line = line;
        sku.skuNo = skuNo;
        if (skuNo != null) {
            if (group.existing == null) {
                plan.report.addError(line, C_SKU_NO, "新建商品不能指定规格编码，编码随商品自动生成");
                sku.broken = true;
            } else {
                Sku existing = spuNoService.findSkuByNo(skuNo);
                if (existing == null || !group.existing.getId().equals(existing.getSpuId())) {
                    plan.report.addError(line, C_SKU_NO, "规格编码不属于该商品：" + skuNo);
                    sku.broken = true;
                } else {
                    sku.existing = existing;
                }
            }
        }
        sku.name = requireSkuText(plan, sku, line, C_SKU_NAME, skuNameRaw, MAX_NAME_LENGTH);
        sku.price = parsePrice(plan, sku, line, priceRaw);
        sku.stock = parseStock(plan, sku, line, row.get(C_STOCK));
        sku.status = parseSkuStatus(plan, sku, line, row.get(C_SKU_STATUS));
        if (sku.existing != null && sku.stock != null) {
            plan.report.addWarning(line, C_STOCK, "已有规格的库存列已忽略（库存请走批量调库存）：" + sku.skuNo);
            sku.stockIgnored = true;
        }
        group.skus.add(sku);
    }

    private void finishCounting(Plan plan) {
        int invalidLines = plan.report.errorLines();
        plan.report.setInvalid(invalidLines);
        plan.report.setValid(plan.report.getTotal() - invalidLines);
        int createSpus = 0;
        int updateSpus = 0;
        int createSkus = 0;
        int updateSkus = 0;
        for (Group group : plan.groups) {
            // 组内任一规格有错，这个商品也不会落库，SPU 计数一并跳过，避免「有错还报要新建 N 个」
            if (group.broken || group.skuBroken || group.skus.stream().anyMatch(sku -> sku.broken)) {
                continue;
            }
            if (group.existing == null) {
                createSpus++;
            } else if (hasSpuChanges(group)) {
                updateSpus++;
            }
            for (SkuLine sku : group.skus) {
                if (sku.broken) {
                    continue;
                }
                if (sku.existing == null) {
                    createSkus++;
                } else {
                    updateSkus++;
                }
            }
        }
        plan.report.setWillCreateSpus(createSpus);
        plan.report.setWillUpdateSpus(updateSpus);
        plan.report.setWillCreateSkus(createSkus);
        plan.report.setWillUpdateSkus(updateSkus);
    }

    private boolean hasSpuChanges(Group group) {
        return group.name != null || group.subTitle != null || group.mainImage != null
                || group.categoryId != null || group.status != null;
    }

    // ---------------------------------------------------------------- 执行

    private ImportResult apply(Plan plan) {
        ImportResult result = new ImportResult();
        for (Group group : plan.groups) {
            String spuNo;
            Long spuId;
            if (group.existing == null) {
                Spu spu = new Spu();
                spu.setName(group.name);
                spu.setSubTitle(group.subTitle);
                spu.setMainImage(group.mainImage);
                spu.setCategoryId(group.categoryId);
                spu.setStatus(group.status == null ? 1 : group.status);
                spu.setTenantId(TenantContext.getTenantId());
                spuMapper.insert(spu);
                spuNo = spuNoService.ensureSpuNo(spu);
                spuId = spu.getId();
                result.setCreatedSpus(result.getCreatedSpus() + 1);
            } else {
                spuId = group.existing.getId();
                spuNo = group.existing.getSpuNo();
                if (hasSpuChanges(group)) {
                    spuMapper.update(null, spuUpdate(group, spuId));
                    result.setUpdatedSpus(result.getUpdatedSpus() + 1);
                }
            }
            for (SkuLine line : group.skus) {
                if (line.stockIgnored) {
                    result.setSkippedStockCells(result.getSkippedStockCells() + 1);
                }
                if (line.existing == null) {
                    Sku sku = new Sku();
                    sku.setSpuId(spuId);
                    sku.setName(line.name);
                    sku.setPrice(line.price);
                    sku.setStock(line.stock == null ? 0 : line.stock);
                    sku.setStatus(line.status == null ? 1 : line.status);
                    sku.setTenantId(TenantContext.getTenantId());
                    skuMapper.insert(sku);
                    spuNoService.ensureSkuNo(sku, spuNo);
                    result.setCreatedSkus(result.getCreatedSkus() + 1);
                } else {
                    skuMapper.update(null, skuUpdate(line, line.existing.getId()));
                    result.setUpdatedSkus(result.getUpdatedSkus() + 1);
                }
            }
        }
        return result;
    }

    /** 只写 CSV 里填了的字段：导入没填 ≠ 要清空，这点与编辑表单的「全量覆盖」相反。 */
    private LambdaUpdateWrapper<Spu> spuUpdate(Group group, Long spuId) {
        LambdaUpdateWrapper<Spu> update = new LambdaUpdateWrapper<Spu>().eq(Spu::getId, spuId);
        update.set(group.name != null, Spu::getName, group.name);
        update.set(group.subTitle != null, Spu::getSubTitle, group.subTitle);
        update.set(group.mainImage != null, Spu::getMainImage, group.mainImage);
        update.set(group.categoryId != null, Spu::getCategoryId, group.categoryId);
        update.set(group.status != null, Spu::getStatus, group.status);
        return update;
    }

    private LambdaUpdateWrapper<Sku> skuUpdate(SkuLine line, Long skuId) {
        LambdaUpdateWrapper<Sku> update = new LambdaUpdateWrapper<Sku>().eq(Sku::getId, skuId);
        update.set(line.name != null, Sku::getName, line.name);
        update.set(line.price != null, Sku::getPrice, line.price);
        update.set(line.status != null, Sku::getStatus, line.status);
        return update;
    }

    // ---------------------------------------------------------------- 解析小工具

    private String requireSpuText(Plan plan, Group group, int line, String field, String raw, int maxLength) {
        String value = trimToNull(raw);
        if (value == null) {
            fail(plan, group, line, field, "不能为空");
            return null;
        }
        if (value.length() > maxLength) {
            fail(plan, group, line, field, "不能超过 " + maxLength + " 字");
            return null;
        }
        return value;
    }

    private String requireSkuText(Plan plan, SkuLine sku, int line, String field, String raw, int maxLength) {
        String value = trimToNull(raw);
        if (value == null) {
            plan.report.addError(line, field, "不能为空");
            sku.broken = true;
            return null;
        }
        if (value.length() > maxLength) {
            plan.report.addError(line, field, "不能超过 " + maxLength + " 字");
            sku.broken = true;
            return null;
        }
        return value;
    }

    private String optionalText(Plan plan, Group group, int line, String field, String raw, int maxLength) {
        String value = trimToNull(raw);
        if (value != null && value.length() > maxLength) {
            fail(plan, group, line, field, "不能超过 " + maxLength + " 字");
            return null;
        }
        return value;
    }

    private BigDecimal parsePrice(Plan plan, SkuLine sku, int line, String raw) {
        String value = trimToNull(raw);
        if (value == null) {
            plan.report.addError(line, C_PRICE, "价格不能为空");
            sku.broken = true;
            return null;
        }
        BigDecimal price;
        try {
            price = new BigDecimal(value);
        } catch (NumberFormatException e) {
            plan.report.addError(line, C_PRICE, "价格格式不正确：" + value);
            sku.broken = true;
            return null;
        }
        if (price.signum() <= 0) {
            plan.report.addError(line, C_PRICE, "价格必须大于 0");
            sku.broken = true;
            return null;
        }
        if (price.scale() > PRICE_SCALE) {
            plan.report.addWarning(line, C_PRICE, "价格超过两位小数，已四舍五入：" + value);
        }
        return price.setScale(PRICE_SCALE, RoundingMode.HALF_UP);
    }

    private Integer parseStock(Plan plan, SkuLine sku, int line, String raw) {
        String value = trimToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            int stock = new BigDecimal(value).intValueExact();
            if (stock < 0) {
                plan.report.addError(line, C_STOCK, "库存不能为负数");
                sku.broken = true;
                return null;
            }
            return stock;
        } catch (NumberFormatException | ArithmeticException e) {
            plan.report.addError(line, C_STOCK, "库存必须是整数：" + value);
            sku.broken = true;
            return null;
        }
    }

    private Long parseLong(Plan plan, Group group, int line, String field, String raw) {
        try {
            return new BigDecimal(raw).longValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            fail(plan, group, line, field, "必须是整数：" + raw);
            return null;
        }
    }

    private Integer parseSpuStatus(Plan plan, Group group, int line, String field, String raw) {
        Integer status = normalizeStatus(raw);
        if (status == null && trimToNull(raw) != null) {
            fail(plan, group, line, field, "只能是 0（下架）或 1（上架）：" + raw);
        }
        return status;
    }

    private Integer parseSkuStatus(Plan plan, SkuLine sku, int line, String raw) {
        Integer status = normalizeStatus(raw);
        if (status == null && trimToNull(raw) != null) {
            plan.report.addError(line, C_SKU_STATUS, "只能是 0（停用）或 1（启用）：" + raw);
            sku.broken = true;
        }
        return status;
    }

    private Integer normalizeStatus(String raw) {
        String value = trimToNull(raw);
        if ("1".equals(value)) {
            return 1;
        }
        if ("0".equals(value)) {
            return 0;
        }
        return null;
    }

    private void fail(Plan plan, Group group, int line, String field, String message) {
        plan.report.addError(line, field, message);
        if (group != null) {
            group.broken = true;
        }
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private byte[] withBom(String csv) {
        return (CsvCodec.BOM + csv).getBytes(StandardCharsets.UTF_8);
    }

    private List<String> rowOf(Spu spu, Sku sku) {
        List<String> row = new ArrayList<>(HEADERS.size());
        if (spu == null) {
            row.addAll(List.of("", "", "", "", "", ""));
        } else {
            row.add(spu.getSpuNo() == null ? "" : spu.getSpuNo());
            row.add(spu.getName() == null ? "" : spu.getName());
            row.add(spu.getSubTitle() == null ? "" : spu.getSubTitle());
            row.add(spu.getCategoryId() == null ? "" : String.valueOf(spu.getCategoryId()));
            row.add(spu.getMainImage() == null ? "" : spu.getMainImage());
            row.add(spu.getStatus() == null ? "" : String.valueOf(spu.getStatus()));
        }
        row.add(sku == null || sku.getSkuNo() == null ? "" : sku.getSkuNo());
        row.add(sku == null || sku.getName() == null ? "" : sku.getName());
        row.add(sku == null || sku.getPrice() == null ? "" : sku.getPrice().setScale(PRICE_SCALE).toPlainString());
        row.add(sku == null || sku.getStock() == null ? "" : String.valueOf(sku.getStock()));
        row.add(sku == null || sku.getStatus() == null ? "" : String.valueOf(sku.getStatus()));
        return row;
    }

    /** 按列名取值：缺列返回 {@code null}，空单元格同样返回 {@code null}（空串与缺失同义）。 */
    private static final class RowReader {

        private final List<String> row;
        private final Map<String, Integer> columnIndex;

        private RowReader(List<String> row, Map<String, Integer> columnIndex) {
            this.row = row;
            this.columnIndex = columnIndex;
        }

        private String get(String column) {
            Integer index = columnIndex.get(column.toLowerCase(Locale.ROOT));
            if (index == null || index >= row.size()) {
                return null;
            }
            return trimToNull(row.get(index));
        }
    }

    /** 一份分析结果：报告 + 待落库的分组计划。 */
    private static final class Plan {

        private final ImportReport report = new ImportReport();
        private final List<Group> groups = new ArrayList<>();
    }

    /** 一个商品（CSV 里由「首行 + 若干续行」组成）。 */
    private static final class Group {

        private int line;
        private String spuNo;
        private Spu existing;
        private boolean broken;
        private boolean skuBroken;
        private String name;
        private String subTitle;
        private String mainImage;
        private Long categoryId;
        private Integer status;
        private final List<SkuLine> skus = new ArrayList<>();
    }

    /** 一行 SKU。 */
    private static final class SkuLine {

        private int line;
        private String skuNo;
        private Sku existing;
        private boolean broken;
        private boolean stockIgnored;
        private String name;
        private BigDecimal price;
        private Integer stock;
        private Integer status;
    }
}
