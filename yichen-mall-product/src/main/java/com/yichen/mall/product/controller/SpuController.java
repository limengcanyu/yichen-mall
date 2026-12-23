package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.product.dto.ImportReport;
import com.yichen.mall.product.dto.ImportResult;
import com.yichen.mall.product.dto.SpuCreateRequest;
import com.yichen.mall.product.dto.SpuStatusRequest;
import com.yichen.mall.product.dto.SpuUpdateRequest;
import com.yichen.mall.product.service.SpuImportService;
import com.yichen.mall.product.service.SpuService;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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
 * 商品 SPU 管理接口。
 */
@Tag(name = "商品 SPU（管理端）", description = "SPU 新建、分页、详情、修改、上下架与 CSV 批量导入导出，仅 ADMIN")
@RestController
@RequestMapping("/api/admin/spus")
public class SpuController {

    private static final MediaType CSV = MediaType.parseMediaType("text/csv;charset=UTF-8");

    private final SpuService spuService;
    private final SpuImportService spuImportService;

    public SpuController(SpuService spuService, SpuImportService spuImportService) {
        this.spuService = spuService;
        this.spuImportService = spuImportService;
    }

    @Operation(summary = "新建 SPU",
            description = "主信息与 SKU 一并落库，SKU 初始库存同时写库存流水；返回新 SPU id")
    @PostMapping
    public R<Long> create(@Valid @RequestBody SpuCreateRequest request) {
        return R.ok(spuService.create(request));
    }

    @Operation(summary = "SPU 分页",
            description = "pageNo 从 1 起、pageSize 默认 10；categoryId 精确筛选、name 模糊匹配、"
                    + "spuNo 精确匹配（商品编码，不模糊）；每项带商品编码、最低 SKU 价、销量与上下架状态")
    @GetMapping
    public R<PageResult<Map<String, Object>>> page(
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String name,
            @RequestParam(required = false) String spuNo) {
        return R.ok(spuService.page(pageNo, pageSize, categoryId, name, spuNo));
    }

    @Operation(summary = "SPU 详情",
            description = "返回主信息、图片与 SKU 列表（含库存、锁定库存、可售量）；SPU 不存在报业务错误")
    @GetMapping("/{id}")
    public R<Map<String, Object>> detail(@PathVariable Long id) {
        return R.ok(spuService.detail(id));
    }

    @Operation(summary = "修改 SPU",
            description = "按路径 id 更新主信息与 SKU；上下架请走专用接口，改价不影响历史订单快照")
    @PutMapping("/{id}")
    public R<Void> update(@PathVariable Long id, @Valid @RequestBody SpuUpdateRequest request) {
        spuService.update(id, request);
        return R.ok();
    }

    @Operation(summary = "上下架 SPU",
            description = "status 1 上架 / 0 下架。下架后买家列表与详情不可见，已有购物车结算会被拒绝")
    @PutMapping("/{id}/status")
    public R<Void> updateStatus(@PathVariable Long id, @Valid @RequestBody SpuStatusRequest request) {
        spuService.updateStatus(id, request.getStatus());
        return R.ok();
    }

    @Operation(summary = "导出商品 CSV",
            description = "一行一个规格，商品级字段只在该商品首行填写；带 UTF-8 BOM，Excel/WPS 双击可直接打开。"
                    + "筛选参数与列表一致（keyword 同时匹配名称与副标题、categoryId 与 status 精确）")
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @Parameter(description = "商品编码，精确匹配（自动转大写）") @RequestParam(required = false) String spuNo,
            @Parameter(description = "名称或副标题关键词，最多 32 字") @RequestParam(required = false) String keyword,
            @Parameter(description = "分类 ID") @RequestParam(required = false) Long categoryId,
            @Parameter(description = "1 上架 / 0 下架") @RequestParam(required = false) Integer status) {
        byte[] body = spuImportService.exportCsv(spuNo, keyword, categoryId, status);
        return download(body, spuImportService.exportFileName());
    }

    @Operation(summary = "下载商品导入模板",
            description = "返回表头 + 2 行「新建商品」示例；改分类与名称即可直接导入")
    @GetMapping("/import-template")
    public ResponseEntity<byte[]> importTemplate() {
        return download(spuImportService.templateCsv(), "spu-import-template.csv");
    }

    @Operation(summary = "预览商品导入",
            description = "上传 CSV 只解析与校验、不落库；返回逐行错误/警告与「将新建/更新」计数。"
                    + "单文件 ≤2MB、≤500 数据行；表头必须含 spuName/skuName/price")
    @PostMapping(value = "/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<ImportReport> previewImport(
            @Parameter(description = "CSV 文件") @RequestParam("file") MultipartFile file) throws IOException {
        return R.ok(spuImportService.preview(file.getBytes()));
    }

    @Operation(summary = "执行商品导入",
            description = "校验通过才落库，任一行有错整批回滚并以业务错误返回第一处问题；"
                    + "已有规格的库存在导入中一律忽略（库存请走调库存接口）")
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<ImportResult> importSpus(
            @Parameter(description = "CSV 文件") @RequestParam("file") MultipartFile file) throws IOException {
        return R.ok(spuImportService.execute(file.getBytes()));
    }

    private ResponseEntity<byte[]> download(byte[] body, String filename) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(CSV);
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        headers.setContentLength(body.length);
        return new ResponseEntity<>(body, headers, HttpStatus.OK);
    }
}
