package com.yichen.mall.replenish.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.replenish.dto.PayableViews;
import com.yichen.mall.replenish.service.PayableService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端应付台账（M71，仅 ADMIN）。
 *
 * <p><b>一条应付 = 一张到货单</b>：金额与 M61 采购金额同源（{@code 入库件数 × 下单成本价快照}），
 * 到期日 = 到货日 + 到货时快照的账期，逾期 = 今天 &gt; 到期日且未付 &gt; 0。
 *
 * <p>本控制器纯读，不写任何表；付款登记在 {@link AdminPaymentController}。
 */
@Tag(name = "管理端应付台账",
        description = "按到货单看应付金额、到期日与逾期，按供应商看未付与账龄分桶；纯读，不写任何表")
@RestController
@RequestMapping("/api/admin/payables")
public class AdminPayableController {

    private final PayableService payableService;

    public AdminPayableController(PayableService payableService) {
        this.payableService = payableService;
    }

    @Operation(summary = "应付汇总",
            description = "days 只认 30/90/180，其余回落 90；窗口按到货时间（今天−days+1 起，含首含尾）。"
                    + "返回应付/已付/未付/逾期未付 KPI、未付金额的账龄 5 桶（未到期 / 0-30 / 31-60 / 61-90 / 90+，"
                    + "合计恒等于未付合计）与供应商排行（未指定供应商恒定排最后）。"
                    + "金额待补的单（有入库行缺成本价）计入 pendingCostCount，不进金额。")
    @GetMapping("/summary")
    public R<PayableViews.Summary> summary(
            @Parameter(description = "区间天数：30 / 90 / 180，缺省 90", example = "90")
            @RequestParam(required = false) String days,
            @Parameter(description = "供应商 ID；0 表示未指定供应商组", example = "1")
            @RequestParam(required = false) Long supplierId,
            @Parameter(description = "关键词：匹配到货单号或供应商名，最多 32 字") @RequestParam(required = false)
            String keyword) {
        return R.ok(payableService.summary(days, supplierId, keyword));
    }

    @Operation(summary = "应付列表",
            description = "到货单粒度，逾期在前（逾期天数倒序）→ 到期日升序 → ID 升序。"
                    + "status 只认 0 未付 / 1 部分已付 / 2 已付清 / 4 金额待补，其余为全部；"
                    + "窗口不截断（台账要看得见旧账），供应商与关键词筛选同汇总。")
    @GetMapping
    public R<PageResult<PayableViews.Row>> list(
            @Parameter(description = "状态：0 未付 / 1 部分已付 / 2 已付清 / 4 金额待补") @RequestParam(required = false)
            String status,
            @Parameter(description = "供应商 ID；0 表示未指定供应商组", example = "1") @RequestParam(required = false)
            Long supplierId,
            @Parameter(description = "关键词：到货单号或供应商名，最多 32 字") @RequestParam(required = false)
            String keyword,
            @Parameter(description = "页码，最小 1", example = "1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，1~100", example = "20") @RequestParam(defaultValue = "20")
            long pageSize) {
        return R.ok(payableService.list(status, supplierId, keyword, pageNo, pageSize));
    }

    @Operation(summary = "应付详情",
            description = "到货明细行（含每行成本价与行金额、缺价行为空）+ 冲过这张到货单的付款记录（含已撤销）。"
                    + "到货单不存在报业务错误。")
    @GetMapping("/{receiptId}")
    public R<PayableViews.Detail> detail(
            @Parameter(description = "到货单 ID（应付主键）", required = true) @PathVariable Long receiptId) {
        return R.ok(payableService.detail(receiptId));
    }
}
