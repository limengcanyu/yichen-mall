package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.trade.dto.OrderInvoiceRequests;
import com.yichen.mall.trade.dto.OrderInvoiceViews;
import com.yichen.mall.trade.service.OrderInvoiceService;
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
 * 管理端订单开票（M78，销项发票）。
 *
 * <p>只做「看到申请 → 开票 / 驳回 → 导出」：不接税控、不对应付、不碰总账（进项在 M77 `purchase-invoices`）。
 */
@RestController
@RequestMapping("/api/admin/order-invoices")
@Tag(name = "管理端·订单开票", description = "买家开票申请的台账、开票、驳回与导出")
public class AdminOrderInvoiceController {

    private final OrderInvoiceService orderInvoiceService;

    public AdminOrderInvoiceController(OrderInvoiceService orderInvoiceService) {
        this.orderInvoiceService = orderInvoiceService;
    }

    @Operation(summary = "开票申请台账", description = "按创建时间倒序；keyword 同时匹配订单号、抬头与发票号")
    @GetMapping
    public R<PageResult<OrderInvoiceViews.View>> page(
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，默认 20") @RequestParam(defaultValue = "20") long pageSize,
            @Parameter(description = "状态：0 待开票 1 已开票 2 已驳回 3 已撤销")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "关键词（订单号 / 抬头 / 发票号），最多 32 字")
            @RequestParam(required = false) String keyword,
            @Parameter(description = "创建起始日 yyyy-MM-dd（含）") @RequestParam(required = false) String from,
            @Parameter(description = "创建截止日 yyyy-MM-dd（含）") @RequestParam(required = false) String to) {
        return R.ok(orderInvoiceService.adminPage(status, keyword, from, to, pageNo, pageSize));
    }

    @Operation(summary = "开票 KPI", description = "待开票看全量，已开票 / 已驳回只算区间内创建的单")
    @GetMapping("/summary")
    public R<OrderInvoiceViews.Summary> summary(
            @Parameter(description = "创建起始日 yyyy-MM-dd（含）") @RequestParam(required = false) String from,
            @Parameter(description = "创建截止日 yyyy-MM-dd（含）") @RequestParam(required = false) String to) {
        return R.ok(orderInvoiceService.summary(from, to));
    }

    @Operation(summary = "开票申请详情",
            description = "附带订单四个金额与**此刻**可开票额，与申请快照不一致时页面要提示先撤销重申请")
    @GetMapping("/{id}")
    public R<OrderInvoiceViews.Detail> detail(@Parameter(description = "申请 ID") @PathVariable Long id) {
        return R.ok(orderInvoiceService.detail(id));
    }

    @Operation(summary = "开票",
            description = "重算订单当前可开票额并与申请快照比对，不一致直接拒绝（不悄悄改金额）；"
                    + "退款中 / 已退款订单不可开票；状态流转用 status=0 条件更新")
    @PostMapping("/{id}/issue")
    public R<OrderInvoiceViews.View> issue(@Parameter(description = "申请 ID") @PathVariable Long id,
                                           @Valid @RequestBody OrderInvoiceRequests.Issue request) {
        return R.ok(orderInvoiceService.issue(id, request, operator()));
    }

    @Operation(summary = "驳回申请", description = "驳回原因 2~100 字；驳回后买家可按当前净额重新申请")
    @PostMapping("/{id}/reject")
    public R<OrderInvoiceViews.View> reject(@Parameter(description = "申请 ID") @PathVariable Long id,
                                            @Valid @RequestBody OrderInvoiceRequests.Reject request) {
        return R.ok(orderInvoiceService.reject(id, request, operator()));
    }

    @Operation(summary = "登记红冲",
            description = "只对「已开票」的票生效；可红冲 = min(票面, 订单退款合计：商品+运费) − 已红冲，"
                    + "超额/未退款/金额三位小数/日期晚于今天一律拒绝；登记不改票面与票状态、不动订单与资金、"
                    + "不写库存流水；红冲单不可撤销、不可删除，记错走「再开蓝票 + 再冲」")
    @PostMapping("/{id}/red")
    public R<OrderInvoiceViews.RedResult> red(@Parameter(description = "申请 ID") @PathVariable Long id,
                                              @Valid @RequestBody OrderInvoiceRequests.Red request) {
        return R.ok(orderInvoiceService.red(id, request, operator()));
    }

    @Operation(summary = "红冲记录", description = "该票的全部红冲登记，按 id 倒序，最多 50 条")
    @GetMapping("/{id}/reds")
    public R<List<OrderInvoiceViews.RedView>> reds(@Parameter(description = "申请 ID") @PathVariable Long id) {
        return R.ok(orderInvoiceService.reds(id));
    }

    @Operation(summary = "导出台账",
            description = "14 列 CSV（UTF-8 BOM，M81 在票面后加了「已红冲 / 剩余可红冲」），同样的筛选条件；"
                    + "超过 5000 行直接拒绝")
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @Parameter(description = "状态：0 待开票 1 已开票 2 已驳回 3 已撤销")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "关键词（订单号 / 抬头 / 发票号），最多 32 字")
            @RequestParam(required = false) String keyword,
            @Parameter(description = "创建起始日 yyyy-MM-dd（含）") @RequestParam(required = false) String from,
            @Parameter(description = "创建截止日 yyyy-MM-dd（含）") @RequestParam(required = false) String to) {
        return CsvDownload.of(orderInvoiceService.export(status, keyword, from, to),
                CsvDownload.stamped("order-invoices"));
    }

    private static String operator() {
        LoginContext.LoginUser user = LoginContext.get();
        if (user == null || user.username() == null || user.username().isBlank()) {
            return "system";
        }
        return user.username();
    }
}
