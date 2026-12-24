package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.trade.dto.SettlementCreateRequest;
import com.yichen.mall.trade.dto.SettlementView;
import com.yichen.mall.trade.service.ExportService;
import com.yichen.mall.trade.service.SettlementService;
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

/**
 * 管理端店铺结算接口（M51）：按时段生成结算单快照，确认或作废。
 *
 * <p>租户由 JWT 决定（MyBatis-Plus 租户插件自动追加条件），每个店只能看到、生成自己的结算单；
 * 平台超管默认在 {@code tid=0}，即平台自营店的结算。
 */
@RestController
@RequestMapping("/api/admin/settlements")
@Tag(name = "管理端-店铺结算", description = "结算单列表、按区间生成、详情、确认、作废（仅 ADMIN，按租户隔离）")
public class AdminSettlementController {

    private final SettlementService settlementService;
    private final ExportService exportService;

    public AdminSettlementController(SettlementService settlementService, ExportService exportService) {
        this.settlementService = settlementService;
        this.exportService = exportService;
    }

    @GetMapping
    @Operation(summary = "结算单列表",
            description = "按状态与开始日期筛选，最近的区间在前。status：0 待确认 / 1 已确认 / 2 已作废；"
                    + "from、to 过滤 periodStart。")
    public R<PageResult<SettlementView>> list(
            @Parameter(description = "状态：0 待确认 1 已确认 2 已作废", example = "0")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "开始日期不早于（yyyy-MM-dd）", example = "2026-01-01")
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate from,
            @Parameter(description = "开始日期不晚于（yyyy-MM-dd）", example = "2026-12-31")
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate to,
            @Parameter(description = "页码，从 1 开始", example = "1")
            @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，上限 100", example = "20")
            @RequestParam(defaultValue = "20") long pageSize) {
        return R.ok(settlementService.page(status, from, to, pageNo, pageSize));
    }

    @PostMapping
    @Operation(summary = "生成结算单",
            description = "按闭开区间 [periodStart 00:00, periodEnd 00:00) 聚合已付款订单与已完成退款，"
                    + "落一张不可改数的快照（0 待确认）。区间不得与同店非作废单据重叠，最长 366 天，"
                    + "结束日期不得晚于明天；区间含今天或未来时返回 partial=true。")
    public R<SettlementView> create(@Valid @RequestBody SettlementCreateRequest request) {
        return R.ok(settlementService.create(request));
    }

    @GetMapping("/export")
    @Operation(summary = "导出结算单 CSV",
            description = "一行一结算单，按 periodStart 过滤（闭开区间），最近的区间在前；"
                    + "带 UTF-8 BOM，Excel/WPS 双击可直接打开；单次上限 5000 行，超出报业务错误。"
                    + "不走统一响应包装，直接返回 text/csv 附件")
    public ResponseEntity<byte[]> export(
            @Parameter(description = "状态：0 待确认 1 已确认 2 已作废", example = "1")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "开始日期不早于（yyyy-MM-dd）", example = "2026-01-01")
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate from,
            @Parameter(description = "开始日期不晚于（yyyy-MM-dd）", example = "2026-12-31")
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate to) {
        return CsvDownload.of(exportService.exportSettlements(status, from, to),
                exportService.settlementsFileName());
    }

    @GetMapping("/{id}")
    @Operation(summary = "结算单详情", description = "跨店查询一律 404 业务错误「结算单不存在」。")    public R<SettlementView> detail(
            @Parameter(description = "结算单 ID", example = "1") @PathVariable Long id) {
        return R.ok(settlementService.detail(id));
    }

    @PutMapping("/{id}/confirm")
    @Operation(summary = "确认结算单",
            description = "0 待确认 → 1 已确认，记录确认人与时间；条件更新，已被处理则报「已被…，请刷新后重试」。")
    public R<SettlementView> confirm(
            @Parameter(description = "结算单 ID", example = "1") @PathVariable Long id) {
        return R.ok(settlementService.confirm(id, operator()));
    }

    @PutMapping("/{id}/void")
    @Operation(summary = "作废结算单",
            description = "0 待确认 → 2 已作废，记操作人与时间，可覆盖备注；已确认的单不能作废。"
                    + "作废后同区间可重新生成。")
    public R<SettlementView> voidOne(
            @Parameter(description = "结算单 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "作废原因（可选，最长 200 字）", example = "金额口径调整")
            @RequestParam(required = false) String remark) {
        return R.ok(settlementService.voidOne(id, operator(), remark));
    }

    /** 操作人留痕：优先用户名，取不到时退化为 admin:userId。 */
    private String operator() {
        LoginContext.LoginUser user = LoginContext.get();
        if (user == null) {
            return "admin";
        }
        return user.username() == null || user.username().isBlank()
                ? "admin:" + user.userId() : user.username();
    }
}
