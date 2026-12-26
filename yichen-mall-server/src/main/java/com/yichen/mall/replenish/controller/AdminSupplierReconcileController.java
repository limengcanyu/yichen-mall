package com.yichen.mall.replenish.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.replenish.dto.SupplierReconcileViews;
import com.yichen.mall.replenish.service.SupplierReconcileService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;


/**
 * 管理端供应商对账（M60，仅 ADMIN）。
 *
 * <p>纯读：按「供应商 × 到货时间窗」汇总到货 / 入库 / 拒收 / 已退 / 待退件数，
 * 五数全部来自既有列（{@code arrived_qty} / {@code qualified+conceded} / {@code rejected_qty} /
 * {@code returned_qty}）。<b>不写任何业务表、不动额度列、不写库存流水</b>。
 *
 * <p>时间锚点是**到货时间**（{@code pms_replenish_receipt.created_at}），退货确认时间不参与归集；
 * 待退是**查询时刻的实时余额**，不是期末快照。
 */
@Tag(name = "管理端供应商对账", description = "按供应商与到货时间窗汇总到货/入库/拒收/已退/待退，含明细与月结 CSV")
@RestController
@RequestMapping("/api/admin/supplier-reconcile")
public class AdminSupplierReconcileController {

    private final SupplierReconcileService supplierReconcileService;

    public AdminSupplierReconcileController(SupplierReconcileService supplierReconcileService) {
        this.supplierReconcileService = supplierReconcileService;
    }

    @Operation(summary = "供应商维度汇总",
            description = "from/to 必填（yyyy-MM-dd，含首含尾，跨度 ≤366 天），时间锚点是到货时间；"
                    + "supplierId 不传为全部、传 0 只看「未指定供应商」组；keyword 匹配供应商名称（≤32 字）。"
                    + "返回全店合计 + 供应商行（按拒收件数倒序、未指定供应商排最后）。")
    @GetMapping("/summary")
    public R<SupplierReconcileViews.Summary> summary(
            @Parameter(description = "统计起始日（含），格式 yyyy-MM-dd", example = "2026-12-01")
            @RequestParam String from,
            @Parameter(description = "统计结束日（含），格式 yyyy-MM-dd", example = "2026-12-31")
            @RequestParam String to,
            @Parameter(description = "供应商 ID；0 表示未指定供应商组", example = "1") @RequestParam(required = false) Long supplierId,
            @Parameter(description = "供应商名称关键词，最多 32 字") @RequestParam(required = false) String keyword) {
        return R.ok(supplierReconcileService.summary(
                SupplierReconcileService.parseDate(from), SupplierReconcileService.parseDate(to),
                supplierId, keyword));
    }

    @Operation(summary = "逐到货明细",
            description = "参数同汇总，另加 skuNo（SKU 编码精确匹配，trim 转大写）与分页；"
                    + "按到货时间倒序，行内五数与该供应商汇总行同源。")
    @GetMapping("/detail")
    public R<PageResult<SupplierReconcileViews.DetailRow>> detail(
            @Parameter(description = "统计起始日（含），格式 yyyy-MM-dd", example = "2026-12-01")
            @RequestParam String from,
            @Parameter(description = "统计结束日（含），格式 yyyy-MM-dd", example = "2026-12-31")
            @RequestParam String to,
            @Parameter(description = "供应商 ID；0 表示未指定供应商组") @RequestParam(required = false) Long supplierId,
            @Parameter(description = "供应商名称关键词，最多 32 字") @RequestParam(required = false) String keyword,
            @Parameter(description = "SKU 编码精确匹配", example = "SP000100-1001") @RequestParam(required = false) String skuNo,
            @Parameter(description = "页码，最小 1", example = "1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "页大小，1~100", example = "10") @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(supplierReconcileService.detail(
                SupplierReconcileService.parseDate(from), SupplierReconcileService.parseDate(to),
                supplierId, keyword, skuNo, pageNo, pageSize));
    }

    @Operation(summary = "月结 CSV 导出",
            description = "供应商维度一家一行（未指定供应商行 code 留空），列与汇总接口同源；"
                    + "不走 R<T>，直接落文件；单次明细超过 20000 行会拒绝并提示缩小区间。")
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @Parameter(description = "统计起始日（含），格式 yyyy-MM-dd", example = "2026-12-01")
            @RequestParam String from,
            @Parameter(description = "统计结束日（含），格式 yyyy-MM-dd", example = "2026-12-31")
            @RequestParam String to,
            @Parameter(description = "供应商 ID；0 表示未指定供应商组") @RequestParam(required = false) Long supplierId) {
        byte[] body = supplierReconcileService.export(
                SupplierReconcileService.parseDate(from), SupplierReconcileService.parseDate(to),
                supplierId);
        return CsvDownload.of(body, CsvDownload.stamped("supplier-reconcile"));
    }
}
