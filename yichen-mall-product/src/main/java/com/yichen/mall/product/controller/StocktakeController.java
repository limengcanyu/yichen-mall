package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.product.dto.StocktakeRequests;
import com.yichen.mall.product.dto.StocktakeViews;
import com.yichen.mall.product.service.StocktakeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端库存盘点单（M62，仅 ADMIN）。
 *
 * <p>盘点单本身<b>不改库存</b>：建单只生成账面快照，填实盘只写明细，
 * 只有「确认」才按差异量调整 {@code pms_sku.stock} 并写 {@code 盘点调整(9)} 流水。
 */
@Tag(name = "库存盘点", description = "盘点单选范围生成账面快照、逐行填实盘、提交审核、确认调整库存与差异导出")
@RestController
@RequestMapping("/api/admin/stocktakes")
public class StocktakeController {

    private final StocktakeService stocktakeService;

    public StocktakeController(StocktakeService stocktakeService) {
        this.stocktakeService = stocktakeService;
    }

    @Operation(summary = "盘点单分页",
            description = "按 id 倒序；status 精确筛选、keyword 同时匹配单号与名称。每行带已盘行数、"
                    + "差异行数与盘盈盘亏件数（按明细现算，不读缓存列）")
    @GetMapping
    public R<PageResult<StocktakeViews.ListRow>> page(
            @Parameter(description = "状态：1 盘点中 / 2 待审核 / 3 已完成 / 4 已取消")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "关键词：单号或名称，最多 32 字") @RequestParam(required = false) String keyword,
            @Parameter(description = "页码，最小 1", example = "1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，1~100", example = "10") @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(stocktakeService.page(status, keyword, pageNo, pageSize));
    }

    @Operation(summary = "盘点 KPI",
            description = "盘点中张数、待审核张数、本月已完成张数，以及本月已完成单的盘盈/盘亏件数合计")
    @GetMapping("/summary")
    public R<StocktakeViews.Summary> summary() {
        return R.ok(stocktakeService.summary());
    }

    @Operation(summary = "新建盘点单",
            description = "scope=1 全量启用 SKU；scope=2 需 categoryId（含子分类，只取启用 SKU）；"
                    + "scope=3 需 skuIds（1~500，允许停用）。生成明细时把当前 stock 写成账面快照，"
                    + "明细超过 2000 行直接拒绝。本接口不改库存")
    @PostMapping
    public R<StocktakeViews.CreateResult> create(@Valid @RequestBody StocktakeRequests.Create request) {
        return R.ok(stocktakeService.create(request, operator()));
    }

    @Operation(summary = "盘点单详情",
            description = "单头 + 汇总（已盘/差异/盘盈/盘亏按明细现算）+ 明细；每行带账面快照、实盘、"
                    + "差异与当前实时库存，便于看清「快照到现在的时点差」")
    @GetMapping("/{id}")
    public R<StocktakeViews.Detail> detail(@Parameter(description = "盘点单 ID") @PathVariable Long id) {
        return R.ok(stocktakeService.detail(id));
    }

    @Operation(summary = "批量保存实盘",
            description = "只覆盖传进来的行，可多次保存；仅「盘点中」可改。同一明细行一次只能填一次；"
                    + "实盘 0~999999，原因最多 100 字")
    @PutMapping("/{id}/items")
    public R<StocktakeViews.Detail> saveCounts(
            @Parameter(description = "盘点单 ID") @PathVariable Long id,
            @Valid @RequestBody StocktakeRequests.CountBatch request) {
        return R.ok(stocktakeService.saveCounts(id, request, operator()));
    }

    @Operation(summary = "提交待审核",
            description = "1 → 2；要求每一行都有实盘，否则拒绝并给出未盘行数。已在待审核时重复提交幂等返回当前单")
    @PostMapping("/{id}/submit")
    public R<StocktakeViews.Detail> submit(@Parameter(description = "盘点单 ID") @PathVariable Long id) {
        return R.ok(stocktakeService.submit(id, operator()));
    }

    @Operation(summary = "确认调整库存",
            description = "2 → 3，整单一个事务：逐 SKU 按「实盘 − 账面」做增量调整并写盘点调整流水（零差异不写）。"
                    + "任一 SKU 盘亏后可用库存不足则整单回滚。已完成时重复确认幂等返回当前单")
    @PostMapping("/{id}/confirm")
    public R<StocktakeViews.Detail> confirm(@Parameter(description = "盘点单 ID") @PathVariable Long id) {
        return R.ok(stocktakeService.confirm(id, operator()));
    }

    @Operation(summary = "取消盘点",
            description = "1/2 → 4；不动库存、不改明细。已取消重复调用幂等返回，已完成不可取消")
    @PostMapping("/{id}/cancel")
    public R<StocktakeViews.Detail> cancel(@Parameter(description = "盘点单 ID") @PathVariable Long id) {
        return R.ok(stocktakeService.cancel(id, operator()));
    }

    @Operation(summary = "导出盘点明细",
            description = "CSV 七列 stocktakeNo,skuNo,skuName,spuName,bookQty,countedQty,diffQty，"
                    + "未盘行 countedQty/diffQty 留空；二进制下载不走 R<T>")
    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> export(@Parameter(description = "盘点单 ID") @PathVariable Long id) {
        return CsvDownload.of(stocktakeService.exportCsv(id), stocktakeService.exportFileName(id));
    }

    /** 操作人记到盘点单上；拿不到登录名时落 system。 */
    private static String operator() {
        LoginContext.LoginUser user = LoginContext.get();
        if (user == null || user.username() == null || user.username().isBlank()) {
            return "system";
        }
        return user.username();
    }
}
