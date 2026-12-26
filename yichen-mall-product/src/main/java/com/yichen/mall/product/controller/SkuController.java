package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.product.dto.PriceImportReport;
import com.yichen.mall.product.dto.PriceImportResult;
import com.yichen.mall.product.dto.SkuCostRequest;
import com.yichen.mall.product.dto.SkuOptionView;
import com.yichen.mall.product.dto.SkuPriceRequest;
import com.yichen.mall.product.dto.SkuStockRequest;
import com.yichen.mall.product.dto.StockImportReport;
import com.yichen.mall.product.dto.StockImportResult;
import com.yichen.mall.product.service.SkuCostService;
import com.yichen.mall.product.service.SkuPriceImportService;
import com.yichen.mall.product.service.SkuPriceService;
import com.yichen.mall.product.service.SkuQueryService;
import com.yichen.mall.product.service.SkuStockImportService;
import com.yichen.mall.product.service.SkuStockService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

/**
 * SKU 管理接口。
 */
@Tag(name = "SKU 库存与价格", description = "后台调整 SKU 可售库存（只动可用库存，不动锁定库存）与售价（只改价格，不动规格集合与库存）")
@RestController
@RequestMapping("/api/admin/skus")
public class SkuController {


    private final SkuStockService skuStockService;
    private final SkuStockImportService skuStockImportService;
    private final SkuPriceService skuPriceService;
    private final SkuPriceImportService skuPriceImportService;
    private final SkuCostService skuCostService;
    private final SkuQueryService skuQueryService;

    public SkuController(SkuStockService skuStockService, SkuStockImportService skuStockImportService,
                         SkuPriceService skuPriceService, SkuPriceImportService skuPriceImportService,
                         SkuCostService skuCostService, SkuQueryService skuQueryService) {
        this.skuStockService = skuStockService;
        this.skuStockImportService = skuStockImportService;
        this.skuPriceService = skuPriceService;
        this.skuPriceImportService = skuPriceImportService;
        this.skuCostService = skuCostService;
        this.skuQueryService = skuQueryService;
    }

    @Operation(summary = "SKU 选项列表",
            description = "按关键词（SKU 编码 / SKU 名称 / 商品名，≤32 字）分页返回 SKU 选项，"
                    + "供盘点「手工选 SKU」等需要挑规格的页面远程搜索；按商品、ID 升序")
    @GetMapping
    public R<PageResult<SkuOptionView>> options(
            @Parameter(description = "关键词，可空") @RequestParam(required = false) String keyword,
            @Parameter(description = "页码，默认 1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，默认 20") @RequestParam(defaultValue = "20")
            long pageSize) {
        return R.ok(skuQueryService.options(keyword, pageNo, pageSize));
    }

    @Operation(summary = "调整可售库存",
            description = "mode=SET 覆盖为绝对值（≥0）；mode=DELTA 增减（结果不得为负）。"
                    + "每次调整写一条 ADJUST 库存流水，返回调整后的 stock 与 lockedStock")
    @PutMapping("/{id}/stock")
    public R<Map<String, Object>> adjustStock(@Parameter(description = "SKU ID") @PathVariable Long id,
                                              @Valid @RequestBody SkuStockRequest request) {
        return R.ok(skuStockService.adjust(id, request));
    }

    @Operation(summary = "导出当前库存 CSV",
            description = "列：skuNo,spuNo,spuName,skuName,price,stock,lockedStock,status；带 UTF-8 BOM，改完另存 CSV 即可回传。"
                    + "keyword 同时匹配规格编码、规格名称与所属商品名称（最多 32 字）")
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @Parameter(description = "商品 ID") @RequestParam(required = false) Long spuId,
            @Parameter(description = "规格编码 / 规格名 / 商品名关键词") @RequestParam(required = false) String keyword) {
        return CsvDownload.of(skuStockImportService.exportCsv(spuId, keyword), skuStockImportService.exportFileName());
    }

    @Operation(summary = "下载库存导入模板",
            description = "返回表头 skuNo,mode,value 与 2 行示例；skuNo 用导出的真实编码，mode 只能是 SET / DELTA")
    @GetMapping("/stock/import-template")
    public ResponseEntity<byte[]> stockTemplate() {
        return CsvDownload.of(skuStockImportService.templateCsv(), "sku-stock-import-template.csv");
    }

    @Operation(summary = "预览库存批量调整",
            description = "上传 skuNo,mode,value 只校验不落库，逐行返回「当前 → 目标」与不可执行原因；"
                    + "单文件 ≤2MB、≤500 数据行、同一 skuNo 在文件内重复即报错")
    @PostMapping(value = "/stock/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<StockImportReport> previewStockImport(
            @Parameter(description = "CSV 文件") @RequestParam("file") MultipartFile file) throws IOException {
        return R.ok(skuStockImportService.preview(file.getBytes()));
    }

    @Operation(summary = "执行库存批量调整",
            description = "逐条走调库存接口（SET/DELTA 语义与 ADJUST 流水一致），任一行不可执行整批回滚；"
                    + "返回调整条数与库存净变化")
    @PostMapping(value = "/stock/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<StockImportResult> importStock(
            @Parameter(description = "CSV 文件") @RequestParam("file") MultipartFile file) throws IOException {
        return R.ok(skuStockImportService.execute(file.getBytes()));
    }

    @Operation(summary = "调整规格售价",
            description = "只改售价，不动库存、库存锁定与规格集合。价格是覆盖语义（不做增减），"
                    + "要求大于 0、最多两位小数、不超过 99999999.99；超两位小数直接拒绝而不四舍五入。"
                    + "已生成订单用的是下单快照不受影响，购物车与商品列表实时取价立即生效")
    @PutMapping("/{id}/price")
    public R<SkuPriceService.PriceChange> changePrice(@Parameter(description = "SKU ID") @PathVariable Long id,
                                                     @Valid @RequestBody SkuPriceRequest request) {
        return R.ok(skuPriceService.change(id, request.getPrice()));
    }

    @Operation(summary = "设置规格采购成本价",
            description = "costPrice 传 null 或 0 为清空（未维护，金额链条一律为空而不是 0），>0 为设置；"
                    + "最多两位小数、上限 99999999.99，超两位小数直接拒绝而不四舍五入。"
                    + "只改当前价：补货单明细里的成本价是生成时快照，历史单金额不受影响；"
                    + "成本价不参与买家侧展示与算价")
    @PutMapping("/{id}/cost-price")
    public R<SkuCostService.CostChange> changeCost(@Parameter(description = "SKU ID") @PathVariable Long id,
                                                   @Valid @RequestBody SkuCostRequest request) {
        return R.ok(skuCostService.change(id, request.getCostPrice()));
    }

    @Operation(summary = "下载改价导入模板",
            description = "返回表头 skuNo,price 与 2 行示例。可直接用「导出当前库存」的文件改 price 列回传，"
                    + "多余列（spuNo/stock 等）会被忽略")
    @GetMapping("/price/import-template")
    public ResponseEntity<byte[]> priceTemplate() {
        return CsvDownload.of(skuPriceImportService.templateCsv(), "sku-price-import-template.csv");
    }

    @Operation(summary = "预览批量改价",
            description = "上传 skuNo,price 只校验不落库，逐行返回「当前价 → 目标价」与不可执行原因；"
                    + "单文件 ≤2MB、≤500 数据行、同一 skuNo 在文件内重复即报错、价格与改前相同判有效（计入未变）")
    @PostMapping(value = "/price/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<PriceImportReport> previewPriceImport(
            @Parameter(description = "CSV 文件") @RequestParam("file") MultipartFile file) throws IOException {
        return R.ok(skuPriceImportService.preview(file.getBytes()));
    }

    @Operation(summary = "执行批量改价",
            description = "逐条走改价接口，任一行不可执行整批回滚；返回改价条数以及其中涨价 / 降价 / 未变的条数")
    @PostMapping(value = "/price/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<PriceImportResult> importPrice(
            @Parameter(description = "CSV 文件") @RequestParam("file") MultipartFile file) throws IOException {
        return R.ok(skuPriceImportService.execute(file.getBytes()));
    }
}
