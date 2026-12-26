package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.product.dto.StocktakeGapViews;
import com.yichen.mall.product.dto.StocktakeRequests;
import com.yichen.mall.product.dto.StocktakeTrendViews;
import com.yichen.mall.product.dto.StocktakeViews;
import com.yichen.mall.product.service.StocktakeGapService;
import com.yichen.mall.product.service.StocktakeService;
import com.yichen.mall.product.service.StocktakeTrendService;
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
    private final StocktakeTrendService stocktakeTrendService;
    private final StocktakeGapService stocktakeGapService;

    public StocktakeController(StocktakeService stocktakeService,
                               StocktakeTrendService stocktakeTrendService,
                               StocktakeGapService stocktakeGapService) {
        this.stocktakeService = stocktakeService;
        this.stocktakeTrendService = stocktakeTrendService;
        this.stocktakeGapService = stocktakeGapService;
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

    // ------------------------------------------------- M63 差异分析（纯读，不改库存）

    @Operation(summary = "盘点差异趋势",
            description = "按完成月份归集的盘盈/盘亏/净差异与单据数、SKU 数；months 只认 3/6/12（其他值回落 6）。"
                    + "空间补零：始终返回 months 个点。只统计已完成单与已盘行，纯读")
    @GetMapping("/trend")
    public R<StocktakeTrendViews.TrendView> trend(
            @Parameter(description = "统计月数：3 / 6 / 12，其他值（含非数字）回落 6", example = "6")
            @RequestParam(required = false) String months) {
        return R.ok(stocktakeTrendService.trend(numberOrNull(months)));
    }

    @Operation(summary = "商品差异排行",
            description = "区间内按 SKU 聚合的盘亏/盘盈排行，只列该方向有量的 SKU，同量按 SKU ID 升序兜底。"
                    + "名称取当前主数据、缺失回退盘点快照；差异量永远来自账面快照。纯读")
    @GetMapping("/sku-ranking")
    public R<StocktakeTrendViews.RankingView> skuRanking(
            @Parameter(description = "统计月数：3 / 6 / 12，其他值（含非数字）回落 6", example = "6")
            @RequestParam(required = false) String months,
            @Parameter(description = "排行方向：loss 盘亏 / gain 盘盈，其他值回落 loss", example = "loss")
            @RequestParam(required = false) String direction,
            @Parameter(description = "取前 N 条，1~20，默认 10；非数字按默认", example = "10")
            @RequestParam(required = false) String limit) {
        return R.ok(stocktakeTrendService.skuRanking(numberOrNull(months), direction,
                numberOrNull(limit)));
    }

    @Operation(summary = "单 SKU 差异历史",
            description = "该 SKU 在区间内每张已完成单的账面/实盘/差异，按完成时间倒序；"
                    + "SKU 不存在（或已删除）返回空点集，不报错。纯读")
    @GetMapping("/sku-history")
    public R<StocktakeTrendViews.SkuHistoryView> skuHistory(
            @Parameter(description = "SKU ID", example = "1000") @RequestParam(required = false) Long skuId,
            @Parameter(description = "统计月数：3 / 6 / 12，其他值（含非数字）回落 6", example = "12")
            @RequestParam(required = false) String months) {
        return R.ok(stocktakeTrendService.skuHistory(skuId, numberOrNull(months)));
    }

    @Operation(summary = "逐行归因",
            description = "只写明细的差异原因编码，不碰数量、不动库存、不写流水、不改单据状态；"
                    + "1/2/3 三种状态都可归因（已完成单可后补），已取消拒绝。只有「已盘且有差异」的行可归因，"
                    + "零差异与未盘行一律拒；reasonCode 传空串表示清空归类。整批一个事务，任一行不合法整批回滚")
    @PutMapping("/{id}/reasons")
    public R<StocktakeViews.Detail> saveReasons(
            @Parameter(description = "盘点单 ID") @PathVariable Long id,
            @Valid @RequestBody StocktakeRequests.ReasonBatch request) {
        return R.ok(stocktakeService.saveReasons(id, request));
    }

    @Operation(summary = "差异归因汇总",
            description = "按原因分组的行数与件数 + 未归因合计；计入条件与 /trend 完全一致"
                    + "（已完成单 + 已盘行 + 差异现算 + 完成时间区间），故同区间件数合计等于该方向 trend 合计。"
                    + "months 只认 3/6/12（其他值回落 6），direction 只认 loss/gain（其他回落 loss）。纯读")
    @GetMapping("/reasons")
    public R<StocktakeViews.ReasonSummaryView> reasonSummary(
            @Parameter(description = "统计月数：3 / 6 / 12，其他值（含非数字）回落 6", example = "6")
            @RequestParam(required = false) String months,
            @Parameter(description = "方向：loss 盘亏 / gain 盘盈，其他值回落 loss", example = "loss")
            @RequestParam(required = false) String direction) {
        return R.ok(stocktakeService.reasonSummary(numberOrNull(months), direction));
    }

    @Operation(summary = "盘点点差解释",
            description = "逐明细行把「生成快照 → 此刻」的库存流水按类型汇总，摊开恒等式"
                    + "「当前 = 账面 + 期间变动 + 差额」；差额（unexplainedQty）是流水解释不了的部分，"
                    + "如实返回不修正、不回填。锁定增量单列不进等式。1/2/3/4 四种状态都可看。纯读")
    @GetMapping("/{id}/gaps")
    public R<StocktakeGapViews.GapView> gaps(@Parameter(description = "盘点单 ID") @PathVariable Long id) {
        return R.ok(stocktakeGapService.gaps(id));
    }

    @Operation(summary = "单行期间流水",
            description = "该明细 SKU 从盘点单生成到此刻的库存流水，时间正序、只返回最近 N 条；"
                    + "limit 只认 20/50/100/200（其他值回落 100）。itemId 不属于该单报「盘点明细不存在」。纯读")
    @GetMapping("/{id}/gaps/{itemId}/logs")
    public R<StocktakeGapViews.LogView> gapLogs(
            @Parameter(description = "盘点单 ID") @PathVariable Long id,
            @Parameter(description = "盘点明细行 ID") @PathVariable Long itemId,
            @Parameter(description = "最近条数：20 / 50 / 100 / 200，其他值回落 100", example = "100")
            @RequestParam(required = false) String limit) {
        return R.ok(stocktakeGapService.logs(id, itemId, numberOrNull(limit)));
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

    /** 查询参数按字符串接、自己转数字：非数字不抛 500，一律当作「没传」走服务层默认。 */
    private static Integer numberOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
