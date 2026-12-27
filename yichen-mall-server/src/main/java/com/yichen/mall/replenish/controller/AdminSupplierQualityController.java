package com.yichen.mall.replenish.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.replenish.dto.SupplierQualityViews;
import com.yichen.mall.replenish.service.SupplierQualityService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端供应商质量分级（M70，仅 ADMIN）。
 *
 * <p>纯读：按「供应商 × 区间」给出合格 / 让步 / 拒收三分、退货处理、A/B/C 评级与环比趋势。
 * <b>不写任何业务表</b>，也不动补货单与库存。
 *
 * <p>与 M69 的分工：M69 管时间（准时率、交付周期分位、超期），本控制器管质量（三分率、退货、评级、趋势）；
 * 两页时间锚点相同（到货时间），所以同窗口的件数可以互相对账。
 */
@Tag(name = "管理端供应商质量分级",
        description = "按供应商与区间汇总合格/让步/拒收三分件数与比率、退货处理、A/B/C 评级与环比趋势，含排行、单供应商明细与质量最差排行")
@RestController
@RequestMapping("/api/admin/supplier-quality")
public class AdminSupplierQualityController {

    private final SupplierQualityService supplierQualityService;

    public AdminSupplierQualityController(SupplierQualityService supplierQualityService) {
        this.supplierQualityService = supplierQualityService;
    }

    @Operation(summary = "供应商质量排行",
            description = "days 只认 30/90/180，其余回落 90；结束日为今天、起始日为 今天−days+1（含首含尾）。"
                    + "supplierId 不传为全部、传 0 只看「未指定供应商」组。"
                    + "返回全店合计 + 供应商行（未指定最后 → C 档优先 → 拒收率 desc → 到货件 desc）。"
                    + "评级为固定阈值：样本 100 件、拒收 2%/5%、退货 50%，样本不足时 grade 为空；"
                    + "环比对照上一等长窗口，趋势带宽 0.50 个百分点。")
    @GetMapping("/summary")
    public R<SupplierQualityViews.Summary> summary(
            @Parameter(description = "区间天数：30 / 90 / 180，缺省 90", example = "90")
            @RequestParam(required = false) String days,
            @Parameter(description = "供应商 ID；0 表示未指定供应商组", example = "1")
            @RequestParam(required = false) Long supplierId) {
        return R.ok(supplierQualityService.summary(SupplierQualityService.parseDays(days), supplierId));
    }

    @Operation(summary = "单供应商质量明细",
            description = "指标 + 环比 + 分月序列（按到货时间归月）+ 到货明细行（拒收件倒序，最多 100 行，"
                    + "超出时 rowsTruncated=true）。supplierId 不传或传 0 表示未指定供应商组。")
    @GetMapping("/detail")
    public R<SupplierQualityViews.Detail> detail(
            @Parameter(description = "区间天数：30 / 90 / 180，缺省 90", example = "90")
            @RequestParam(required = false) String days,
            @Parameter(description = "供应商 ID；0 表示未指定供应商组", example = "1")
            @RequestParam(required = false) Long supplierId) {
        return R.ok(supplierQualityService.detail(supplierId, SupplierQualityService.parseDays(days)));
    }

    @Operation(summary = "质量最差的到货行",
            description = "跨供应商列出有拒收的到货明细行，按拒收件数倒序、到货时间升序；"
                    + "limit 缺省 10，只能是 1~20（超出报「条数只能是 1~20 条」）。")
    @GetMapping("/worst")
    public R<SupplierQualityViews.Worst> worst(
            @Parameter(description = "区间天数：30 / 90 / 180，缺省 90", example = "90")
            @RequestParam(required = false) String days,
            @Parameter(description = "返回条数，1~20，缺省 10", example = "10")
            @RequestParam(required = false) String limit) {
        return R.ok(supplierQualityService.worst(
                SupplierQualityService.parseDays(days), SupplierQualityService.parseLimit(limit)));
    }
}
