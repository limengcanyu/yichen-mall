package com.yichen.mall.replenish.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.replenish.dto.PrepaymentRequests;
import com.yichen.mall.replenish.dto.PrepaymentViews;
import com.yichen.mall.replenish.service.PrepaymentService;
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
 * 管理端预付账款（M84 登记/冲抵/作废，M85 退回，仅 ADMIN）。
 *
 * <p>预付是<b>资产</b>：登记那一刻钱已经从资金账户出去了，之后到货才变成应付，
 * 付款登记时可以用这张预付单的余额冲抵（{@code POST /api/admin/payments} 的 {@code prepaymentId}）。
 * <b>冲抵不动账户余额</b>——钱早就付过了，改了余额等于把同一笔钱扣两次。
 * 退回（M85）是这笔资产的<b>回吐</b>：供应商把钱退回来，账户余额<b>流入</b>（第八来源），
 * 预付单的 {@code refunded_amount} 累加，{@code used + refunded = amount} 时整单「已退回」。
 */
@Tag(name = "管理端预付账款", description = "登记/查看/作废供应商预付款，查询预付余额供付款冲抵，登记与撤销预付款退回")
@RestController
@RequestMapping("/api/admin/prepayments")
public class AdminPrepaymentController {

    private final PrepaymentService prepaymentService;

    public AdminPrepaymentController(PrepaymentService prepaymentService) {
        this.prepaymentService = prepaymentService;
    }

    @Operation(summary = "预付单列表",
            description = "按业务日期倒序。keyword 同时匹配预付单号与供应商名；from/to 按业务日期过滤（含端点）。"
                    + "响应带全店六数（预付总额 / 已冲抵 / 已退回 / 可用余额 / 有效单数 / 本月新增），"
                    + "六数不受筛选影响。")
    @GetMapping
    public R<PrepaymentViews.ListView> list(
            @Parameter(description = "供应商 ID", example = "1") @RequestParam(required = false) Long supplierId,
            @Parameter(description = "状态：1 有效 / 2 已用完 / 3 已作废 / 4 已退回", example = "1")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "业务日期起（yyyy-MM-dd，含）", example = "2026-12-01")
            @RequestParam(required = false) String from,
            @Parameter(description = "业务日期止（yyyy-MM-dd，含）", example = "2026-12-31")
            @RequestParam(required = false) String to,
            @Parameter(description = "关键词：预付单号或供应商名，最多 32 字") @RequestParam(required = false)
            String keyword,
            @Parameter(description = "页码，最小 1", example = "1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，1~100", example = "20") @RequestParam(defaultValue = "20")
            long pageSize) {
        return R.ok(prepaymentService.list(supplierId, status, from, to, keyword, pageNo, pageSize));
    }

    @Operation(summary = "供应商级预付汇总",
            description = "只算有效单（1 有效 / 2 已用完），作废不计；按可用余额倒序，合计 = 各行累加。")
    @GetMapping("/summary")
    public R<PrepaymentViews.Summary> summary() {
        return R.ok(prepaymentService.summary());
    }

    @Operation(summary = "可冲抵的预付单（付款抽屉选项）",
            description = "某供应商下仍有余额的有效预付单，老的排在前面，最多 50 条。supplierId 必填。")
    @GetMapping("/options")
    public R<List<PrepaymentViews.View>> options(
            @Parameter(description = "供应商 ID", required = true, example = "1")
            @RequestParam(required = false) Long supplierId) {
        return R.ok(prepaymentService.options(supplierId));
    }

    @Operation(summary = "预付单详情",
            description = "单头 + 冲抵明细（按冲抵时间倒序）+ 退回记录（按退回日期倒序）。"
                    + "被撤销的付款/退回都会列出来，分别带 paymentVoided 与 statusLabel=已撤销。")
    @GetMapping("/{id}")
    public R<PrepaymentViews.Detail> detail(
            @Parameter(description = "预付单 ID", required = true) @PathVariable Long id) {
        return R.ok(prepaymentService.detail(id));
    }

    @Operation(summary = "登记预付",
            description = "钱在这一刻从账户出去：落供应商与账户名称快照，业务日期不晚于今天，"
                    + "落在已结账期间直接拒（M75）。金额 > 0、最多两位小数、整数位 ≤8。"
                    + "单号 PP+yyyyMMdd+6 位，撞号顺延。不改库存、不写库存流水。")
    @PostMapping
    public R<PrepaymentViews.View> create(@Valid @RequestBody PrepaymentRequests.Create request) {
        return R.ok(prepaymentService.create(request, operator()));
    }

    @Operation(summary = "作废预付",
            description = "仅完全未动过的预付单可作废（usedAmount = 0 且 refundedAmount = 0），原因必填 ≤100 字；"
                    + "作废后资金账户余额自然回升（预付只算 status 1/2）。重复作废幂等返回当前单。")
    @PostMapping("/{id}/void")
    public R<PrepaymentViews.View> voidPrepayment(
            @Parameter(description = "预付单 ID", required = true) @PathVariable Long id,
            @Valid @RequestBody PrepaymentRequests.Void request) {
        return R.ok(prepaymentService.voidOne(id, request));
    }

    @Operation(summary = "登记预付款退回",
            description = "供应商把没冲抵掉的预付退回来：钱这一刻流入资金账户（第八来源），"
                    + "预付单 refundedAmount 累加、可退余额 = amount − usedAmount − refundedAmount。"
                    + "金额 > 0、最多两位小数、整数位 ≤8，不得超过可退余额；退回日期不晚于今天、不早于预付日期；"
                    + "账户须启用且不在已结账期。额度由条件 UPDATE 守，并发被抢报「退回失败，请刷新后重试」。"
                    + "退回后 used + refunded 追平总额则整单转「4 已退回」。单号 PR+yyyyMMdd+6 位。")
    @PostMapping("/{id}/refunds")
    public R<PrepaymentViews.Refund> refund(
            @Parameter(description = "预付单 ID", required = true) @PathVariable Long id,
            @Valid @RequestBody PrepaymentRequests.Refund request) {
        return R.ok(prepaymentService.refund(id, request, operator()));
    }

    @Operation(summary = "预付单的退回记录",
            description = "按退回日期倒序；已撤销的也列出（status=1、带 voidReason）。")
    @GetMapping("/{id}/refunds")
    public R<List<PrepaymentViews.Refund>> refunds(
            @Parameter(description = "预付单 ID", required = true) @PathVariable Long id) {
        return R.ok(prepaymentService.refunds(id));
    }

    @Operation(summary = "导出预付单（CSV）",
            description = "14 列：prepayNo,payDate,supplierName,amount,usedAmount,refundedAmount,refundable,"
                    + "balance,accountName,methodLabel,statusLabel,remark,applyCount,refundCount；"
                    + "UTF-8 带 BOM，单次 ≤20000 行。")
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @Parameter(description = "供应商 ID", example = "1") @RequestParam(required = false) Long supplierId,
            @Parameter(description = "状态：1 有效 / 2 已用完 / 3 已作废 / 4 已退回", example = "1")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "业务日期起（yyyy-MM-dd，含）", example = "2026-12-01")
            @RequestParam(required = false) String from,
            @Parameter(description = "业务日期止（yyyy-MM-dd，含）", example = "2026-12-31")
            @RequestParam(required = false) String to,
            @Parameter(description = "关键词：预付单号或供应商名，最多 32 字") @RequestParam(required = false)
            String keyword) {
        return CsvDownload.of(prepaymentService.export(supplierId, status, from, to, keyword),
                CsvDownload.stamped("prepayments"));
    }

    private static String operator() {
        LoginContext.LoginUser user = LoginContext.get();
        if (user == null || user.username() == null || user.username().isBlank()) {
            return "system";
        }
        return user.username();
    }
}
