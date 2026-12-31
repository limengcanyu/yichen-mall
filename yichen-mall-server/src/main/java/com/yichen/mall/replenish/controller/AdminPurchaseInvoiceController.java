package com.yichen.mall.replenish.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.replenish.dto.GrIrTraceViews;
import com.yichen.mall.replenish.dto.PurchaseInvoiceRequests;
import com.yichen.mall.replenish.dto.PurchaseInvoiceViews;
import com.yichen.mall.replenish.service.GrIrTraceService;
import com.yichen.mall.replenish.service.PurchaseInvoiceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理端采购发票（M77，仅 ADMIN）。
 *
 * <p>发票是独立维度：只记录「供应商开了多少票」，<b>不改应付金额（M61 现算）、不改付款（M71 按到货单冲销）</b>，
 * 也不碰库存。作废只置状态，待开票额随 {@code status = 1} 过滤自动回落。
 */
@Tag(name = "管理端采购发票", description = "发票台账、登记（逐到货单开票）、作废、可开票到货单清单、汇总与 CSV 导出")
@RestController
@RequestMapping("/api/admin/purchase-invoices")
public class AdminPurchaseInvoiceController {

    private final PurchaseInvoiceService invoiceService;
    private final GrIrTraceService traceService;

    public AdminPurchaseInvoiceController(PurchaseInvoiceService invoiceService, GrIrTraceService traceService) {
        this.invoiceService = invoiceService;
        this.traceService = traceService;
    }

    @Operation(summary = "发票台账",
            description = "按开票日期倒序（同日按登记时间倒序）；默认含已作废发票（status 2），金额统计只算有效的。"
                    + "keyword 同时匹配发票号与供应商名（≤32 字）；supplierId=0 只看「未指定供应商」（不会出现，历史兜底）。")
    @GetMapping
    public R<PageResult<PurchaseInvoiceViews.Row>> list(
            @Parameter(description = "供应商 ID") @RequestParam(required = false) Long supplierId,
            @Parameter(description = "状态：1 有效 / 2 已作废") @RequestParam(required = false) Integer status,
            @Parameter(description = "开票日期起（含），格式 yyyy-MM-dd") @RequestParam(required = false) String from,
            @Parameter(description = "开票日期止（含），格式 yyyy-MM-dd") @RequestParam(required = false) String to,
            @Parameter(description = "关键词：发票号或供应商名，最多 32 字") @RequestParam(required = false)
            String keyword,
            @Parameter(description = "页码，最小 1", example = "1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，1~100", example = "20") @RequestParam(defaultValue = "20")
            long pageSize) {
        return R.ok(invoiceService.list(supplierId, status, from, to, keyword, pageNo, pageSize));
    }

    @Operation(summary = "发票汇总",
            description = "区间内有效发票的张数与三个金额（不含税 / 税额 / 价税合计），加当前<b>全量</b>待开票口径："
                    + "可开票张数、待开票金额、金额待补张数、有价差的到货单数与价差合计（超开为正、欠开为负）。"
                    + "from 缺省为本月 1 日、to 缺省为今天。")
    @GetMapping("/summary")
    public R<PurchaseInvoiceViews.Summary> summary(
            @Parameter(description = "开票日期起（含），格式 yyyy-MM-dd") @RequestParam(required = false) String from,
            @Parameter(description = "开票日期止（含），格式 yyyy-MM-dd") @RequestParam(required = false) String to) {
        return R.ok(invoiceService.summary(from, to));
    }

    @Operation(summary = "可开票到货单",
            description = "待开票额 = 入库金额 − 该单其它有效发票已开，只列 > 0 的单；金额待补（缺成本价）的单不进清单，"
                    + "另给 pendingCostCount 提示。按到货时间升序（先到的先开），默认最多 50 行、上限 200。")
    @GetMapping("/open-receipts")
    public R<PurchaseInvoiceViews.OpenReceipts> openReceipts(
            @Parameter(description = "供应商 ID") @RequestParam(required = false) Long supplierId,
            @Parameter(description = "关键词：到货单号或供应商名，最多 32 字") @RequestParam(required = false)
            String keyword,
            @Parameter(description = "最多返回行数，1~200", example = "50") @RequestParam(required = false)
            Integer limit) {
        return R.ok(invoiceService.openReceipts(supplierId, keyword, limit));
    }

    @Operation(summary = "见票付款选票清单（M80）",
            description = "某供应商当前还能按票付的「票对」：一行 = 一张有效发票 × 一张到货单。"
                    + "payableNow = min(票级剩余 = 开票额 − 该票对该单已付, 单级剩余 = min(应付, 已开票) − 该单已付)，"
                    + "只出 payableNow > 0 的行；按到货时间升序、同单按发票 id 升序，默认 50 行、上限 200。"
                    + "付款登记要求 invoiceId 必填时，前端用这份清单让用户按票勾选。")
    @GetMapping("/payment-options")
    public R<PurchaseInvoiceViews.PaymentOptions> paymentOptions(
            @Parameter(description = "供应商 ID；不传 = 全部供应商") @RequestParam(required = false) Long supplierId,
            @Parameter(description = "关键词：到货单号 / 供应商名 / 发票号，最多 32 字")
            @RequestParam(required = false) String keyword,
            @Parameter(description = "最多返回行数，1~200", example = "50") @RequestParam(required = false)
            Integer limit) {
        return R.ok(invoiceService.paymentOptions(supplierId, keyword, limit));
    }

    @Operation(summary = "发票详情",
            description = "头 + 逐到货单明细：本行开票额、该单入库金额、累计开票额、开票前待开票额、累计价差；"
                    + "作废信息（时间 / 人 / 原因）在详情里。")
    @GetMapping("/{id}")
    public R<PurchaseInvoiceViews.Detail> detail(
            @Parameter(description = "发票 ID", required = true) @PathVariable Long id) {
        return R.ok(invoiceService.detail(id));
    }

    @Operation(summary = "登记发票",
            description = "明细 1~50 行、同一到货单只能出现一次；每行金额 ≤ 该单待开票额（超额给待开票额）；"
                    + "到货单必须属于所选供应商，未指定供应商的到货单不能开票；金额待补（缺成本价）禁止开票；"
                    + "同供应商同号有效票不重复（作废后可重登）；税率只收 0/6/9/13；开票日期不晚于今天。"
                    + "金额服务端重算：不含税 = Σ 明细、税额 = 不含税 × 税率 / 100、价税合计 = 两者相加。"
                    + "不改应付、不改付款、不碰库存。")
    @PostMapping
    public R<PurchaseInvoiceViews.CreateResult> create(
            @Valid @RequestBody PurchaseInvoiceRequests.Create request) {
        return R.ok(invoiceService.create(request, operator()));
    }

    @Operation(summary = "作废发票",
            description = "1 有效 → 2 已作废，写作废时间 / 人 / 原因；明细保留，待开票额随状态过滤自动回落，"
                    + "同号可重新登记。重复作废幂等返回详情。")
    @PostMapping("/{id}/void")
    public R<PurchaseInvoiceViews.Detail> voidInvoice(
            @Parameter(description = "发票 ID", required = true) @PathVariable Long id,
            @Valid @RequestBody PurchaseInvoiceRequests.Void request) {
        return R.ok(invoiceService.voidInvoice(id, request, operator()));
    }

    @Operation(summary = "登记红字发票（红冲）",
            description = "只对「有效发票」生效：逐行指定蓝字明细（invoiceItemId）并填本行红冲额，"
                    + "行额不得超过该行可红冲额（本行开票额 − 已红冲），明细合计必须等于头金额（服务端按行重算）。"
                    + "红冲额累加到明细行，于是「有效票已开额」自动降为净额 —— 可开票额度恢复、见票付款上限下降。"
                    + "不改票面、不改票状态、不动库存与资金；红冲单不可撤销。")
    @PostMapping("/{id}/red")
    public R<PurchaseInvoiceViews.Detail> red(
            @Parameter(description = "发票 ID", required = true) @PathVariable Long id,
            @Valid @RequestBody PurchaseInvoiceRequests.Red request) {
        return R.ok(invoiceService.red(id, request, operator()));
    }

    @Operation(summary = "红字发票记录",
            description = "该票的红冲单（红冲日期倒序），带逐到货单行的红冲明细；没有红冲返回空数组")
    @GetMapping("/{id}/reds")
    public R<List<PurchaseInvoiceViews.Red>> reds(
            @Parameter(description = "发票 ID", required = true) @PathVariable Long id) {
        return R.ok(invoiceService.reds(id));
    }

    @Operation(summary = "GR/IR 差额溯源汇总（M83）",
            description = "把「已入库未开票」拆开：五金额（应付 / 净开票 / 已被票覆盖 / 未开票 / 超开票）、"
                    + "五计数（未开票 / 部分 / 已开满 / 超开 / 金额待补）、未开票余额的账龄四档、逐供应商小计。"
                    + "全部由逐到货单行累加，所以合计恒等于行求和；已开票一律按 M82 净额（票面 − 已红冲）。"
                    + "区间左闭右开、按到货时间；supplierId=0 只看「未指定供应商」；超过 20000 张到货单拒绝。")
    @GetMapping("/gr-ir")
    public R<GrIrTraceViews.Summary> grIr(
            @Parameter(description = "供应商 ID；0 表示未指定供应商") @RequestParam(required = false) Long supplierId,
            @Parameter(description = "到货日期起（含），格式 yyyy-MM-dd") @RequestParam(required = false) String from,
            @Parameter(description = "到货日期止（含），格式 yyyy-MM-dd") @RequestParam(required = false) String to,
            @Parameter(description = "关键词：到货单号或供应商名，最多 32 字") @RequestParam(required = false)
            String keyword) {
        return R.ok(traceService.summary(supplierId, from, to, keyword));
    }

    @Operation(summary = "GR/IR 差额溯源明细",
            description = "与汇总同一筛选，逐到货单一行：应付、净开票、已被票覆盖、未开票、超开票、有效票张数、"
                    + "已红冲、账龄天数、状态（0 未开票 / 1 部分 / 2 已开满 / 3 超开 / 4 金额待补）。"
                    + "status 是派生值所以在服务层筛；按到货时间升序；limit 默认 500、上限 2000，truncated 标记是否被截。")
    @GetMapping("/gr-ir/rows")
    public R<GrIrTraceViews.Rows> grIrRows(
            @Parameter(description = "供应商 ID；0 表示未指定供应商") @RequestParam(required = false) Long supplierId,
            @Parameter(description = "状态：0 未开票 / 1 部分开票 / 2 已开满 / 3 超开票 / 4 金额待补")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "到货日期起（含），格式 yyyy-MM-dd") @RequestParam(required = false) String from,
            @Parameter(description = "到货日期止（含），格式 yyyy-MM-dd") @RequestParam(required = false) String to,
            @Parameter(description = "关键词：到货单号或供应商名，最多 32 字") @RequestParam(required = false)
            String keyword,
            @Parameter(description = "返回条数，默认 500、上限 2000") @RequestParam(required = false) Integer limit) {
        return R.ok(traceService.rows(supplierId, status, from, to, keyword, limit));
    }

    @Operation(summary = "GR/IR 差额溯源导出",
            description = "与明细同一筛选，逐到货单一行、12 列（receiptNo, arrivedAt, supplierName, payableAmount, "
                    + "invoicedAmount, openAmount, overAmount, invoiceCount, redAmount, ageDays, status, statusLabel），"
                    + "缺价单的金额写空串；UTF-8 BOM，不走 R<T>；与明细同一 2000 行上限。")
    @GetMapping("/gr-ir/export")
    public ResponseEntity<byte[]> grIrExport(
            @Parameter(description = "供应商 ID；0 表示未指定供应商") @RequestParam(required = false) Long supplierId,
            @Parameter(description = "状态：0 未开票 / 1 部分开票 / 2 已开满 / 3 超开票 / 4 金额待补")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "到货日期起（含），格式 yyyy-MM-dd") @RequestParam(required = false) String from,
            @Parameter(description = "到货日期止（含），格式 yyyy-MM-dd") @RequestParam(required = false) String to,
            @Parameter(description = "关键词：到货单号或供应商名，最多 32 字") @RequestParam(required = false)
            String keyword) {
        return CsvDownload.of(traceService.export(supplierId, status, from, to, keyword),
                CsvDownload.stamped("gr-ir-trace"));
    }

    @Operation(summary = "台账 CSV 导出",
            description = "与台账同一筛选，一行一张发票，覆盖的到货单号用「;」拼接；14 列"
                    + "（M82 在 amount 后插入 redAmount、netAmount），UTF-8 BOM。"
                    + "不走 R<T>，直接落文件；超过 5000 行拒绝并提示缩小筛选范围。")
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @Parameter(description = "供应商 ID") @RequestParam(required = false) Long supplierId,
            @Parameter(description = "状态：1 有效 / 2 已作废") @RequestParam(required = false) Integer status,
            @Parameter(description = "开票日期起（含），格式 yyyy-MM-dd") @RequestParam(required = false) String from,
            @Parameter(description = "开票日期止（含），格式 yyyy-MM-dd") @RequestParam(required = false) String to,
            @Parameter(description = "关键词：发票号或供应商名，最多 32 字") @RequestParam(required = false)
            String keyword) {
        return CsvDownload.of(invoiceService.export(supplierId, status, from, to, keyword),
                CsvDownload.stamped("purchase-invoices"));
    }

    /** 操作人记到发票上；拿不到登录名时落 system。 */
    private static String operator() {
        LoginContext.LoginUser user = LoginContext.get();
        if (user == null || user.username() == null || user.username().isBlank()) {
            return "system";
        }
        return user.username();
    }
}
