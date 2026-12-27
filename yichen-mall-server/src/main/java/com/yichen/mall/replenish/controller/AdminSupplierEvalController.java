package com.yichen.mall.replenish.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.replenish.dto.SupplierEvalViews;
import com.yichen.mall.replenish.service.SupplierEvalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端供应商交付绩效（M69，仅 ADMIN）。
 *
 * <p>纯读：按「供应商 × 区间」给出准时率、交付周期分位、拒收率与入库金额。
 * <b>不写任何业务表</b>；承诺到货日（{@code expected_date}）的录入侵在建单与标记已下单接口里（M69-1）。
 *
 * <p>口径要点：时间锚点是<b>首到货时间</b>，准时的判据是「首到货日 &lt;= 承诺到货日」（当天算准时）；
 * 只统计填了交期的单，并用 {@code coverRate} 明示覆盖率；件数与金额复用 M60 对账的窗口聚合，
 * 所以本页与对账页的件数必然相等。
 */
@Tag(name = "管理端供应商交付绩效",
        description = "按供应商与区间汇总准时率/交付周期分位/拒收率/入库金额，含排行、单供应商明细与超期排行")
@RestController
@RequestMapping("/api/admin/supplier-eval")
public class AdminSupplierEvalController {

    private final SupplierEvalService supplierEvalService;

    public AdminSupplierEvalController(SupplierEvalService supplierEvalService) {
        this.supplierEvalService = supplierEvalService;
    }

    @Operation(summary = "供应商绩效排行",
            description = "days 只认 30/90/180，其余回落 90；结束日为今天、起始日为 今天−days+1（含首含尾）。"
                    + "supplierId 不传为全部、传 0 只看「未指定供应商」组。"
                    + "返回全店合计 + 供应商行（未指定最后 → 超期单 desc → 拒收率 desc → 入库金额 desc）。"
                    + "准时率只按「填了承诺到货日」的单算，coverRate 说明覆盖率。")
    @GetMapping("/summary")
    public R<SupplierEvalViews.Summary> summary(
            @Parameter(description = "区间天数：30 / 90 / 180，缺省 90", example = "90")
            @RequestParam(required = false) String days,
            @Parameter(description = "供应商 ID；0 表示未指定供应商组", example = "1")
            @RequestParam(required = false) Long supplierId) {
        return R.ok(supplierEvalService.summary(SupplierEvalService.parseDays(days), supplierId));
    }

    @Operation(summary = "单供应商绩效明细",
            description = "指标 + 分月序列（按首到货归月，件数与汇总同源）+ 单据清单（首到货倒序，最多 50 条，"
                    + "超出时 ordersTruncated=true）。supplierId 不传或传 0 表示未指定供应商组。")
    @GetMapping("/detail")
    public R<SupplierEvalViews.Detail> detail(
            @Parameter(description = "区间天数：30 / 90 / 180，缺省 90", example = "90")
            @RequestParam(required = false) String days,
            @Parameter(description = "供应商 ID；0 表示未指定供应商组", example = "1")
            @RequestParam(required = false) Long supplierId) {
        return R.ok(supplierEvalService.detail(supplierId, SupplierEvalService.parseDays(days)));
    }

    @Operation(summary = "超期最严重的单",
            description = "跨供应商列出首到货晚于承诺到货日的单，按超期天数倒序、单号升序；"
                    + "limit 缺省 10，只能是 1~20（超出报「条数只能是 1~20 条」）。")
    @GetMapping("/late")
    public R<SupplierEvalViews.Late> late(
            @Parameter(description = "区间天数：30 / 90 / 180，缺省 90", example = "90")
            @RequestParam(required = false) String days,
            @Parameter(description = "返回条数，1~20，缺省 10", example = "10")
            @RequestParam(required = false) String limit) {
        return R.ok(supplierEvalService.late(
                SupplierEvalService.parseDays(days), SupplierEvalService.parseLimit(limit)));
    }
}
