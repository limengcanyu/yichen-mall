package com.yichen.mall.refundanalysis.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.refundanalysis.dto.RefundAnalysisViews;
import com.yichen.mall.refundanalysis.service.RefundAnalysisService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端售后退款归因（仅 ADMIN，M87）。
 *
 * <p>三个端点全部<b>纯读</b>：不改售后单、不落统计结果、不加缓存。参数一律收 {@code String} 自解析
 * ——日期非法报「日期格式不正确」而不是 HTTP 500，{@code type} 非 1/2/3 报中文业务错误，
 * {@code limit} 非数字回落 50（同 M60 / M63 / M68 的既有约定）。
 *
 * <p>路径挂在 {@code /api/admin/refund-analysis} 下：与既有 {@code /api/admin/refunds}、
 * {@code /api/admin/refund-reasons} 不重叠。
 */
@Tag(name = "管理端-售后归因",
        description = "售后退款的原因分布、SKU 排行与原因 × SKU 导出（纯读，按申请时间归集）")
@RestController
@RequestMapping("/api/admin/refund-analysis")
public class AdminRefundAnalysisController {

    private final RefundAnalysisService refundAnalysisService;

    public AdminRefundAnalysisController(RefundAnalysisService refundAnalysisService) {
        this.refundAnalysisService = refundAnalysisService;
    }

    @Operation(summary = "归因概览",
            description = "统计区间左闭右开、按售后申请时间（apply_time，空则 created_at）归集；"
                    + "只计入 0 待审核 / 1 已退款 / 4 待买家退货 / 5 待商家收货 / 6 待商家补发 / 7 换货完成 / "
                    + "8 待买家补款，已拒绝(2)、已撤销(3)、已超时关闭(9) 一律不计（售后未成立）。"
                    + "refundAmount 是单头实退金额（换货恒 0），skuAmount 是明细「单价 × 件数」的商品金额，"
                    + "amountGap 是两者之差（优惠/积分分摊与换货造成），三者如实下发、互不折算。"
                    + "ratio 按件数、四舍五入到 0.1%，分母为 0 时为 null；未分类（原因码为空或字典失效）"
                    + "恒排最后并计入合计。本视图口径与看板按退款到账时间（refund_time）的金额不可直接对比。")
    @GetMapping("/summary")
    public R<RefundAnalysisViews.Summary> summary(
            @Parameter(description = "统计起始日（含），yyyy-MM-dd；必填，缺省或非法一律报「日期格式不正确」",
                    required = true, example = "2026-12-03")
            @RequestParam(required = false) String from,
            @Parameter(description = "统计结束日（含），yyyy-MM-dd；必填，缺省或非法一律报「日期格式不正确」",
                    required = true, example = "2027-01-01")
            @RequestParam(required = false) String to,
            @Parameter(description = "售后类型：1 仅退款 / 2 退货退款 / 3 换货，不传为全部", example = "2")
            @RequestParam(required = false) String type,
            @Parameter(description = "原因编码；传 UNCLASSIFIED 只看未分类", example = "QUALITY_ISSUE")
            @RequestParam(required = false) String reasonCode) {
        return R.ok(refundAnalysisService.summary(from, to, type, reasonCode));
    }

    @Operation(summary = "SKU 售后排行",
            description = "按 SKU 归集件数、商品金额与售后单笔数，排序为「件数 desc → 金额 desc → skuId asc」"
                    + "（件数是跨仅退款/退货退款/换货唯一可比指标，换货金额恒 0，只按金额排会把换货全沉底）。"
                    + "total 是满足筛选的分组总数，被 limit 截断时 truncated 为 true；"
                    + "amountTotal 是全量商品金额合计（= 概览的 skuAmount），不受 keyword 与 limit 影响。"
                    + "topReason 取该 SKU 件数最多的原因码（并列取字典 sort_no 小的）；"
                    + "供应商取 pms_sku.supplier_id 的主供应商，未指定时 supplierId 为 0、名称为空串。")
    @GetMapping("/skus")
    public R<RefundAnalysisViews.SkuRanking> skus(
            @Parameter(description = "统计起始日（含），yyyy-MM-dd；必填，缺省或非法一律报「日期格式不正确」",
                    required = true, example = "2026-12-03")
            @RequestParam(required = false) String from,
            @Parameter(description = "统计结束日（含），yyyy-MM-dd；必填，缺省或非法一律报「日期格式不正确」",
                    required = true, example = "2027-01-01")
            @RequestParam(required = false) String to,
            @Parameter(description = "售后类型：1 仅退款 / 2 退货退款 / 3 换货，不传为全部", example = "3")
            @RequestParam(required = false) String type,
            @Parameter(description = "原因编码；传 UNCLASSIFIED 只看未分类", example = "SIZE_NOT_FIT")
            @RequestParam(required = false) String reasonCode,
            @Parameter(description = "关键字，匹配 SKU 编码 / SKU 名 / 商品名 / 售后快照名，≤32 字")
            @RequestParam(required = false) String keyword,
            @Parameter(description = "返回条数 1~200，非数字回落 50", example = "50")
            @RequestParam(required = false) String limit) {
        return R.ok(refundAnalysisService.skus(from, to, type, reasonCode, keyword, limit));
    }

    @Operation(summary = "归因明细导出",
            description = "导出「原因 × SKU」组合 CSV（9 列：reasonCode,reasonName,skuNo,skuName,spuName,"
                    + "supplierName,qty,amount,count），UTF-8 带 BOM，不走 R<T> 包装；"
                    + "amount 用商品金额口径（换货 0）；未分类行 reasonCode 写空、reasonName 写「未分类」；"
                    + "未指定供应商写空串。超过 20000 行直接拒绝，需缩小区间。")
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @Parameter(description = "统计起始日（含），yyyy-MM-dd；必填，缺省或非法一律报「日期格式不正确」",
                    required = true, example = "2026-12-03")
            @RequestParam(required = false) String from,
            @Parameter(description = "统计结束日（含），yyyy-MM-dd；必填，缺省或非法一律报「日期格式不正确」",
                    required = true, example = "2027-01-01")
            @RequestParam(required = false) String to,
            @Parameter(description = "售后类型：1 仅退款 / 2 退货退款 / 3 换货，不传为全部", example = "2")
            @RequestParam(required = false) String type,
            @Parameter(description = "原因编码；传 UNCLASSIFIED 只看未分类", example = "QUALITY_ISSUE")
            @RequestParam(required = false) String reasonCode) {
        byte[] body = refundAnalysisService.export(from, to, type, reasonCode);
        return CsvDownload.of(body, CsvDownload.stamped("refund-analysis"));
    }
}
