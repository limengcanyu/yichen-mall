package com.yichen.mall.payment.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.payment.dto.ReconBatchDetailView;
import com.yichen.mall.payment.dto.ReconBatchView;
import com.yichen.mall.payment.dto.ReconDiffView;
import com.yichen.mall.payment.dto.ReconHandleRequest;
import com.yichen.mall.payment.dto.ReconRemarkRequest;
import com.yichen.mall.payment.dto.ReconRunRequest;
import com.yichen.mall.payment.service.ReconService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;

/**
 * 管理端支付对账接口（M54）：按渠道与账期拉渠道账单，与库内成功支付单逐笔比对。
 *
 * <p>对账是<b>旁路</b>：全程只读 {@code oms_pay_record}，差异只标记与留痕，
 * 绝不自动改单或自动退款。租户由 JWT 决定（租户插件自动追加条件），各店只看自己的账。
 */
@RestController
@RequestMapping("/api/admin/recon")
@Tag(name = "管理端-支付对账", description = "执行对账、CSV 导入、批次与差异查询、差异处理、作废、差异导出（仅 ADMIN，按租户隔离）")
public class AdminReconController {

    /** 对账单文件上限 2MB（与 Service 同口径，先在这里挡掉超大文件，不去读进内存）。 */
    private static final long MAX_FILE_BYTES = 2L * 1024 * 1024;

    private final ReconService reconService;

    public AdminReconController(ReconService reconService) {
        this.reconService = reconService;
    }

    @PostMapping("/batches")
    @Operation(summary = "执行对账",
            description = "按渠道与账期拉渠道账单，与库内成功支付单逐笔比对，落批次与差异（快照，生成后金额不变）。"
                    + "库内锚点是 pay_time 落在账期日全天；同一渠道同一账期只允许一份非作废批次，重复执行报已有单号。"
                    + "inject 仅模拟渠道生效（channelOnly/localOnly/amountMismatch），用于演示与回归造差异；"
                    + "真实渠道未配置账单下载时直接报业务错误。")
    public R<ReconBatchDetailView> run(@Valid @RequestBody ReconRunRequest request) {
        return R.ok(reconService.run(request, operator()));
    }

    @PostMapping(value = "/batches/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "导入渠道对账单并执行对账",
            description = "上传渠道对账单 CSV（表头必须含 outTradeNo,channelTradeNo,amount,paidAt，顺序无关；"
                    + "paidAt 可空，支持 yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd），≤2MB、≤5000 行、"
                    + "文件内 outTradeNo 不得重复；解析后与库内成功支付单逐笔比对。")
    public R<ReconBatchDetailView> importCsv(
            @Parameter(description = "支付渠道编码", example = "mock") @RequestParam String channel,
            @Parameter(description = "账期日（yyyy-MM-dd）", example = "2026-12-23")
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate reconDate,
            @Parameter(description = "备注（可选，最长 200 字）") @RequestParam(required = false) String remark,
            @Parameter(description = "渠道对账单 CSV 文件") @RequestParam("file") MultipartFile file) {
        byte[] content;
        try {
            if (file == null || file.isEmpty()) {
                throw new BizException("对账单文件为空");
            }
            if (file.getSize() > MAX_FILE_BYTES) {
                throw new BizException("对账单文件不能超过 2MB");
            }
            content = file.getBytes();
        } catch (IOException e) {
            throw new BizException("对账单文件读取失败，请重试");
        }
        return R.ok(reconService.importCsv(channel, reconDate, remark, content, operator()));
    }

    @GetMapping("/batches")
    @Operation(summary = "对账批次列表",
            description = "按渠道、状态与账期筛选，最近的账期在前、同账期按批次倒序。"
                    + "status：0 待处理 / 1 已平账 / 2 已处理完 / 9 已作废。")
    public R<PageResult<ReconBatchView>> list(
            @Parameter(description = "支付渠道编码", example = "mock") @RequestParam(required = false) String channel,
            @Parameter(description = "状态：0 待处理 1 已平账 2 已处理完 9 已作废", example = "0")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "账期日不早于（yyyy-MM-dd）", example = "2026-12-01")
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate from,
            @Parameter(description = "账期日不晚于（yyyy-MM-dd）", example = "2026-12-31")
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate to,
            @Parameter(description = "页码，从 1 开始", example = "1")
            @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，上限 100", example = "20")
            @RequestParam(defaultValue = "20") long pageSize) {
        return R.ok(reconService.page(channel, status, from, to, pageNo, pageSize));
    }

    @GetMapping("/batches/{id}")
    @Operation(summary = "对账批次详情",
            description = "返回批次汇总（库内/渠道笔数金额、一致与差异）与按类型分布（渠道独有/库内独有/金额不符）"
                    + "以及待处理与差异总笔数。")
    public R<ReconBatchDetailView> detail(
            @Parameter(description = "批次 ID", example = "1") @PathVariable Long id) {
        return R.ok(reconService.detail(id));
    }

    @GetMapping("/batches/{id}/diffs")
    @Operation(summary = "对账差异列表",
            description = "按差异类型与处理状态筛选，按差异 id 升序（与对账输出顺序一致）。"
                    + "diffType：1 渠道独有 / 2 库内独有 / 3 金额不符；status：0 待处理 / 1 已处理 / 2 已忽略。")
    public R<PageResult<ReconDiffView>> diffs(
            @Parameter(description = "批次 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "差异类型：1 渠道独有 2 库内独有 3 金额不符", example = "3")
            @RequestParam(required = false) Integer diffType,
            @Parameter(description = "处理状态：0 待处理 1 已处理 2 已忽略", example = "0")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "页码，从 1 开始", example = "1")
            @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，上限 100", example = "20")
            @RequestParam(defaultValue = "20") long pageSize) {
        return R.ok(reconService.diffs(id, diffType, status, pageNo, pageSize));
    }

    @PostMapping("/diffs/{id}/handle")
    @Operation(summary = "处理对账差异",
            description = "0 待处理 → 1 已处理 / 2 已忽略，记处理人与备注；只标记，不改金额、不动支付单。"
                    + "该批次已无待处理差异时，批次状态自动从 0 待处理推到 2 已处理完（汇总金额不变）。")
    public R<ReconDiffView> handle(
            @Parameter(description = "差异 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody ReconHandleRequest request) {
        return R.ok(reconService.handle(id, request.getAction(), request.getRemark(), operator()));
    }

    @PostMapping("/batches/{id}/void")
    @Operation(summary = "作废对账批次",
            description = "0/1/2 → 9 已作废，记作废人与时间、可覆盖备注；已作废的再作废报错。"
                    + "作废后同渠道同账期可重新对账。")
    public R<ReconBatchView> voidOne(
            @Parameter(description = "批次 ID", example = "1") @PathVariable Long id,
            @RequestBody(required = false) ReconRemarkRequest request) {
        String remark = request == null ? null : request.getRemark();
        return R.ok(reconService.voidOne(id, remark, operator()));
    }

    @GetMapping("/batches/{id}/export")
    @Operation(summary = "导出对账差异 CSV",
            description = "11 列固定：reconNo,channel,reconDate,diffType,diffTypeLabel,payNo,orderNo,"
                    + "channelTradeNo,localAmount,channelAmount,diffAmount；带 UTF-8 BOM，Excel/WPS 可直接打开；"
                    + "一次性给全，超 5000 行报业务错误。不走统一响应包装，直接返回 text/csv 附件。")
    public ResponseEntity<byte[]> export(
            @Parameter(description = "批次 ID", example = "1") @PathVariable Long id) {
        return CsvDownload.of(reconService.exportDiffs(id), CsvDownload.stamped("recon-diffs"));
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
