package com.yichen.mall.replenish.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.replenish.dto.ReplenishRequests;
import com.yichen.mall.replenish.dto.ReplenishViews;
import com.yichen.mall.replenish.service.ReplenishReceiptService;
import com.yichen.mall.replenish.service.ReplenishService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * 管理端库存预警与补货建议（M55）+ 采购到货回填（M56，仅 ADMIN）。
 *
 * <p>补货单本身只记录采购意向、**不改任何库存**；只有「登记到货」（M56）会真入库，
 * 走 {@code SkuStockService.receive}（+n 且写 {@code 采购入库(8)} 流水）。建议量与预览共用
 * 同一段算法，前端传的数值不被信任。
 */
@Tag(name = "管理端补货建议", description = "补货参数、建议补货量预览、补货单生成与状态流转、采购到货登记、明细导出")
@RestController
@RequestMapping("/api/admin/replenish")
public class AdminReplenishController {

    private final ReplenishService replenishService;
    private final ReplenishReceiptService receiptService;

    public AdminReplenishController(ReplenishService replenishService,
                                    ReplenishReceiptService receiptService) {
        this.replenishService = replenishService;
        this.receiptService = receiptService;
    }

    @Operation(summary = "补货参数列表",
            description = "按 SKU 查看补货参数，附带 SKU 编码/名称、当前可售与近 30 天日均销量；"
                    + "keyword 同时匹配 SKU 编码、SKU 名称与商品名，无命中时返回空页。")
    @GetMapping("/rules")
    public R<PageResult<ReplenishViews.RuleView>> rules(
            @Parameter(description = "关键词：SKU 编码 / SKU 名称 / 商品名") @RequestParam(required = false) String keyword,
            @Parameter(description = "页码，最小 1", example = "1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，1~100", example = "10") @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(replenishService.rules(keyword, pageNo, pageSize));
    }

    @Operation(summary = "批量保存补货参数",
            description = "按 skuId upsert，一次最多 50 条；同一 SKU 重复提交直接拒绝；"
                    + "安全库存 >=0、覆盖天数 1~90、起订量 1~9999。SKU 不存在或已停用时整批拒绝。")
    @PostMapping("/rules")
    public R<Integer> saveRules(@Valid @RequestBody ReplenishRequests.RuleBatch request) {
        return R.ok(replenishService.saveRules(request.items()));
    }

    @Operation(summary = "修改补货参数",
            description = "只改参数不改 SKU 绑定；字段为 null 表示不修改。")
    @PutMapping("/rules/{id}")
    public R<ReplenishViews.RuleView> updateRule(
            @Parameter(description = "规则ID") @PathVariable Long id,
            @Valid @RequestBody ReplenishRequests.RuleUpdate request) {
        return R.ok(replenishService.updateRule(id, request));
    }

    @Operation(summary = "启停补货参数",
            description = "只收 0/1；停用后该 SKU 不再出现在建议与补货单里。")
    @PutMapping("/rules/{id}/status")
    public R<Void> updateRuleStatus(
            @Parameter(description = "规则ID") @PathVariable Long id,
            @Valid @RequestBody ReplenishRequests.Status request) {
        replenishService.updateRuleStatus(id, request.enabled());
        return R.ok(null);
    }

    @Operation(summary = "建议补货量预览",
            description = "实时计算，不落库。salesDays 为销售窗口（1~90，缺省 30），口径是"
                    + "「窗口内已付款件数 ÷ 天数」；coverDays 传值时覆盖各 SKU 的规则值（试算用）。"
                    + "建议量 = ceil(日均 × 覆盖天数) + 安全库存 − 可售，再按起订量向上取整；"
                    + "不缺货返回 0。noRuleLowCount 是未配置启用规则且可售低于低库存阈值的 SKU 数。")
    @GetMapping("/preview")
    public R<ReplenishViews.PreviewView> preview(
            @Parameter(description = "销售窗口天数，1~90", example = "30") @RequestParam(required = false) Integer salesDays,
            @Parameter(description = "覆盖天数覆盖值，1~90，留空按各 SKU 规则", example = "15")
            @RequestParam(required = false) Integer coverDays,
            @Parameter(description = "关键词：SKU 编码 / SKU 名称 / 商品名") @RequestParam(required = false) String keyword,
            @Parameter(description = "只看缺货（建议量 > 0）", example = "true") @RequestParam(required = false) Boolean onlyLow) {
        return R.ok(replenishService.preview(salesDays, coverDays, keyword, onlyLow));
    }

    @Operation(summary = "生成补货单",
            description = "按勾选的 skuIds（去重后 1~200 个）逐个重算建议量，只把确实缺货的写入明细；"
                    + "SKU 不存在、未配置规则、已有待下单补货单、库存充足都会进 skipped 并说明原因。"
                    + "服务端重算，前端传的数值不被采信；补货单不改库存。"
                    + "M57 起按 SKU 的主供应商自动拆单（未指定供应商的一组单独成单、不阻断）："
                    + "orders[] 逐张返回，只生成一张时顶层仍回填 orderId/replenishNo，多张时为 null 并给 splitHint。")
    @PostMapping("/orders")
    public R<ReplenishViews.CreateResult> createOrder(@Valid @RequestBody ReplenishRequests.OrderCreate request) {
        return R.ok(replenishService.createOrder(request, operator()));
    }

    @Operation(summary = "补货单列表",
            description = "按创建时间倒序；from/to 为日期且 to 含当天，倒挂报「开始日期不能晚于结束日期」。")
    @GetMapping("/orders")
    public R<PageResult<ReplenishViews.OrderView>> orders(
            @Parameter(description = "0 待下单 1 已下单 2 已取消 3 部分到货 4 已到货")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "创建日期起（含）") @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = "创建日期止（含当天）") @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @Parameter(description = "页码", example = "1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数", example = "10") @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(replenishService.orders(status, from, to, pageNo, pageSize));
    }

    @Operation(summary = "补货单详情",
            description = "单头 + 明细快照（按 SKU 升序，带每行已到/剩余可到）+ 到货记录（最近 20 条、倒序）。")
    @GetMapping("/orders/{id}")
    public R<ReplenishViews.OrderDetailView> orderDetail(@Parameter(description = "补货单ID") @PathVariable Long id) {
        return R.ok(replenishService.orderDetail(id));
    }

    @Operation(summary = "标记补货单已下单",
            description = "只允许 0 待下单 → 1 已下单；条件更新失败会给「状态已被其他操作改变」提示。"
                    + "M69 起可同时补填承诺到货日（expectedDate），但只在创建时没填过时生效——"
                    + "补货单一旦有交期就不可改（改交期会让历史准时率悄悄变化），传不同值会被拒。")
    @PutMapping("/orders/{id}/markOrdered")
    public R<ReplenishViews.OrderView> markOrdered(
            @Parameter(description = "补货单ID") @PathVariable Long id,
            @Valid @RequestBody(required = false) ReplenishRequests.OrderedRequest request) {
        return R.ok(replenishService.markOrdered(id,
                request == null ? null : request.remark(),
                request == null ? null : request.expectedDate(), operator()));
    }

    @Operation(summary = "取消补货单", description = "只允许 0 待下单 → 2 已取消。")
    @PutMapping("/orders/{id}/cancel")
    public R<ReplenishViews.OrderView> cancel(
            @Parameter(description = "补货单ID") @PathVariable Long id,
            @Valid @RequestBody(required = false) ReplenishRequests.Remark request) {
        return R.ok(replenishService.cancel(id, request == null ? null : request.remark()));
    }

    @Operation(summary = "登记采购到货",
            description = "把到货件数回填到补货明细并真入库：可用库存 +n、写「采购入库(8)」流水、留一张到货单。"
                    + "只允许「已下单」「部分到货」的单子；逐行 arrived + n <= suggestQty，超收整体拒绝；"
                    + "全部到齐转「已到货」并记 received_at，否则转「部分到货」。"
                    + "SKU 已删除拒绝；同一明细行一次提交里不能重复。服务端算总额，不做冲销。")
    @PostMapping("/orders/{id}/receipts")
    public R<ReplenishViews.ReceiveResult> createReceipt(
            @Parameter(description = "补货单ID") @PathVariable Long id,
            @Valid @RequestBody ReplenishRequests.ReceiptCreate request) {
        return R.ok(receiptService.receive(id, request, operator()));
    }

    @Operation(summary = "补货单到货记录",
            description = "按 id 倒序返回该补货单的所有到货单（每条带明细行），最多 20 条；"
                    + "补货单详情里的 receipts 与之同源。")
    @GetMapping("/orders/{id}/receipts")
    public R<List<ReplenishViews.ReceiptView>> receipts(@Parameter(description = "补货单ID") @PathVariable Long id) {
        return R.ok(receiptService.receiptsOf(id));
    }

    @Operation(summary = "导出补货单明细",
            description = "CSV，10 列 replenishNo/skuNo/skuName/spuName/availableStock/dailySales/"
                    + "coverDays/safetyStock/minOrderQty/suggestQty，UTF-8 BOM；文件名 replenish-明细号.csv。")
    @GetMapping("/orders/{id}/export")
    public ResponseEntity<byte[]> export(@Parameter(description = "补货单ID") @PathVariable Long id) {
        ReplenishViews.OrderDetailView detail = replenishService.orderDetail(id);
        byte[] body = replenishService.exportCsv(id);
        return CsvDownload.of(body, "replenish-" + detail.order().replenishNo() + ".csv");
    }

    /** 操作人记到补货单上；拿不到登录名时落 system（定时/脚本场景）。 */
    private static String operator() {
        LoginContext.LoginUser user = LoginContext.get();
        if (user == null || user.username() == null || user.username().isBlank()) {
            return "system";
        }
        return user.username();
    }
}
