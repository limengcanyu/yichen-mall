package com.yichen.mall.replenish.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.replenish.dto.BankStatementRequests;
import com.yichen.mall.replenish.dto.BankStatementViews;
import com.yichen.mall.replenish.service.BankStatementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

/**
 * 管理端银行对账（M76，仅 ADMIN）。
 *
 * <p>对账单只是外部参照物：导入 → 自动/手工勾对账内流水 → 余额调节表 → 定稿。
 * <b>任何接口都不会改动账户余额</b>，余额永远是 M73 的六来源现算；定稿要求差额为 0。
 */
@Tag(name = "管理端银行对账", description = "银行对账单导入、账内流水勾对与余额调节表")
@RestController
@RequestMapping("/api/admin/bank-statements")
public class AdminBankStatementController {

    private final BankStatementService statementService;

    public AdminBankStatementController(BankStatementService statementService) {
        this.statementService = statementService;
    }

    @Operation(summary = "对账单导入预览",
            description = "只校验不落库：表头必须含 7 列、金额恒正且最多两位小数、同文件银行流水号不得重复、"
                    + "最多 2000 行、区间 ≤366 天。停用账户允许（历史期间对账），以 warnings 提示。")
    @PostMapping("/preview")
    public R<BankStatementViews.Preview> preview(
            @Parameter(description = "对账账户 ID", required = true) @RequestParam(required = false) Long accountId,
            @Parameter(description = "对账单 CSV 文件（≤2MB）") @RequestPart(value = "file", required = false)
            MultipartFile file) {
        return R.ok(statementService.preview(accountId, bytesOf(file)));
    }

    @Operation(summary = "导入对账单",
            description = "一次写入批次与逐行（区间取最早/最晚流水日期，银行期末余额取末行余额）；"
                    + "有任一校验错误整批拒绝。批次号 BD+yyyyMMdd+6 位，撞号顺延。")
    @PostMapping
    public R<BankStatementViews.Detail> create(
            @Parameter(description = "对账账户 ID", required = true) @RequestParam(required = false) Long accountId,
            @Parameter(description = "备注（≤255 字）") @RequestParam(required = false) String remark,
            @Parameter(description = "对账单 CSV 文件（≤2MB）") @RequestPart(value = "file", required = false)
            MultipartFile file) {
        return R.ok(statementService.create(accountId, remark, bytesOf(file), operator()));
    }

    @Operation(summary = "对账批次列表",
            description = "账户 / 状态 / 区间三段筛选，分页；已勾行数现算（不落冗余列）；"
                    + "KPI 为全店口径（批次数 / 未定稿批次数 / 待勾对行数 / 最近一期差额）。")
    @GetMapping
    public R<BankStatementViews.ListView> list(
            @Parameter(description = "账户 ID") @RequestParam(required = false) Long accountId,
            @Parameter(description = "状态：1 对账中 / 2 已定稿，其它值回落全部") @RequestParam(required = false)
            String status,
            @Parameter(description = "区间起（含），yyyy-MM-dd") @RequestParam(required = false) String from,
            @Parameter(description = "区间止（含），yyyy-MM-dd") @RequestParam(required = false) String to,
            @Parameter(description = "页码，最小 1", example = "1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，1~100", example = "20") @RequestParam(defaultValue = "20")
            long pageSize) {
        return R.ok(statementService.list(accountId, status, from, to, pageNo, pageSize));
    }

    @Operation(summary = "对账批次详情",
            description = "批次头 + 余额调节表（四数 + 差额）+ 逐行（未勾行带候选提示所需字段）+ "
                    + "账有银无段（区间内有效但未被勾的账内流水）。")
    @GetMapping("/{id}")
    public R<BankStatementViews.Detail> detail(
            @Parameter(description = "批次 ID", required = true) @PathVariable Long id) {
        return R.ok(statementService.detail(id));
    }

    @Operation(summary = "自动勾对",
            description = "同账户 + 同方向 + 同金额 + 日期差 ≤3 天且候选唯一才勾；返回"
                    + "{matched, ambiguous, noCandidate, remain}，三个分类之和等于勾对前的未勾行数。")
    @PostMapping("/{id}/auto-match")
    public R<BankStatementViews.AutoMatchResult> autoMatch(
            @Parameter(description = "批次 ID", required = true) @PathVariable Long id) {
        return R.ok(statementService.autoMatch(id, operator()));
    }

    @Operation(summary = "某条银行行的可勾候选",
            description = "同账户、同方向、同金额、日期差 ≤3 天、有效且未被任何批次勾对，最多 20 条。")
    @GetMapping("/{id}/candidates")
    public R<List<BankStatementViews.Flow>> candidates(
            @Parameter(description = "批次 ID", required = true) @PathVariable Long id,
            @Parameter(description = "银行行 ID", required = true) @RequestParam Long lineId) {
        return R.ok(statementService.candidates(id, lineId));
    }

    @Operation(summary = "手工勾对",
            description = "一条银行行勾到一条账内流水（1:1）。校验同账户、同方向、同金额、日期窗口内，"
                    + "且该账内流水未被任何批次勾过；条件更新失败报「该行已被勾对」。")
    @PostMapping("/lines/{lineId}/match")
    public R<BankStatementViews.Detail> match(
            @Parameter(description = "银行行 ID", required = true) @PathVariable Long lineId,
            @Valid @RequestBody BankStatementRequests.Match request) {
        return R.ok(statementService.match(lineId, request, operator()));
    }

    @Operation(summary = "取消勾对",
            description = "只允许未定稿批次；清空该行的来源、单据、方式、时间与人。")
    @PostMapping("/lines/{lineId}/unmatch")
    public R<BankStatementViews.Detail> unmatch(
            @Parameter(description = "银行行 ID", required = true) @PathVariable Long lineId) {
        return R.ok(statementService.unmatch(lineId));
    }

    @Operation(summary = "定稿",
            description = "要求银行期末余额非空且调节表差额为 0，否则拒绝并给出差额；"
                    + "定稿后勾对冻结。已定稿重复调用幂等返回。")
    @PostMapping("/{id}/settle")
    public R<BankStatementViews.Detail> settle(
            @Parameter(description = "批次 ID", required = true) @PathVariable Long id) {
        return R.ok(statementService.settle(id, operator()));
    }

    @Operation(summary = "取消定稿",
            description = "已定稿 → 对账中，清定稿人与时间；未定稿重复调用幂等返回。")
    @PostMapping("/{id}/unsettle")
    public R<BankStatementViews.Detail> unsettle(
            @Parameter(description = "批次 ID", required = true) @PathVariable Long id) {
        return R.ok(statementService.unsettle(id));
    }

    @Operation(summary = "删除批次",
            description = "只允许未定稿且零勾对：批次是外部数据拷贝，删了不可恢复。批次与逐行一并逻辑删除。")
    @DeleteMapping("/{id}")
    public R<Void> delete(
            @Parameter(description = "批次 ID", required = true) @PathVariable Long id) {
        statementService.delete(id);
        return R.ok();
    }

    @Operation(summary = "对账单 CSV 导出",
            description = "逐行 13 列（批次/账户/流水/勾对结果），勾对列为文案；不走 R<T>，直接落文件。")
    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> export(
            @Parameter(description = "批次 ID", required = true) @PathVariable Long id) {
        return CsvDownload.of(statementService.export(id), CsvDownload.stamped("bank-statement-" + id));
    }

    /** 读上传文件字节；读不出来按业务错误返回（避免 500 与裸 IOException）。 */
    private static byte[] bytesOf(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请上传对账单文件");
        }
        try {
            return file.getBytes();
        } catch (IOException ex) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "对账单文件读取失败，请重试");
        }
    }

    /** 操作人记到批次与勾对行上；拿不到登录名时落 system。 */
    private static String operator() {
        LoginContext.LoginUser user = LoginContext.get();
        if (user == null || user.username() == null || user.username().isBlank()) {
            return "system";
        }
        return user.username();
    }
}
