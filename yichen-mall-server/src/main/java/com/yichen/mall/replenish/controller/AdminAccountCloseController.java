package com.yichen.mall.replenish.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.replenish.dto.AccountCloseRequests;
import com.yichen.mall.replenish.dto.AccountCloseViews;
import com.yichen.mall.replenish.service.AccountCloseService;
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

/**
 * 管理端资金结账（M75，仅 ADMIN）。
 *
 * <p>结账 = 把「这一期我认了」落成快照并锁住区间：结账后该账户在该日期区间内的付款 / 费用 / 转账
 * （含撤销）一律被拒，历史数字不再随当前状态漂移。快照永不回写，之后发生的跨期退款只体现为
 * 「快照 vs 实时」的差异。反结账只允许剥该账户的最后一期，原因必填、留痕。
 */
@Tag(name = "管理端资金结账", description = "资金账户的日结快照、结账锁定与反结账")
@RestController
@RequestMapping("/api/admin/account-closes")
public class AdminAccountCloseController {

    private final AccountCloseService closeService;

    public AdminAccountCloseController(AccountCloseService closeService) {
        this.closeService = closeService;
    }

    @Operation(summary = "结账批次列表",
            description = "区间按「与本批有交集」过滤，最长不限（列表只读）；账户 ID 走 EXISTS 匹配批次明细。"
                    + "KPI 的差异只算最近一期（已重开的期不算账）。含已重开的批次，状态列区分。")
    @GetMapping
    public R<AccountCloseViews.ListView> list(
            @Parameter(description = "区间起（含），yyyy-MM-dd") @RequestParam(required = false) String from,
            @Parameter(description = "区间止（含），yyyy-MM-dd") @RequestParam(required = false) String to,
            @Parameter(description = "账户 ID（只看涉及该账户的批次）") @RequestParam(required = false)
            Long accountId,
            @Parameter(description = "状态：1 已结账 / 2 已重开，其它值回落全部") @RequestParam(required = false)
            String status,
            @Parameter(description = "页码，最小 1", example = "1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，1~100", example = "20") @RequestParam(defaultValue = "20")
            long pageSize) {
        return R.ok(closeService.list(from, to, accountId, status, pageNo, pageSize));
    }

    @Operation(summary = "新建结账批次",
            description = "accountIds 留空 = 全部启用账户；显式指定可含停用账户（停用同样不许往回记账），"
                    + "但全部停用时拒绝。区间不得含未来日期、最长 366 天；同一账户同一日期不能被两批覆盖"
                    + "（逐账户预检，整批拒绝）。落库逐账户快照，快照永不回写。")
    @PostMapping
    public R<AccountCloseViews.Detail> create(@Valid @RequestBody AccountCloseRequests.Save request) {
        return R.ok(closeService.create(request, operator()));
    }

    @Operation(summary = "结账批次详情",
            description = "批次 + 逐账户快照（区间五数 + 五来源分项）+ 每行实时重算的期末与差异；"
                    + "差异非零说明结账后发生过跨期退款，快照不回写，需反结账后处理。")
    @GetMapping("/{id}")
    public R<AccountCloseViews.Detail> detail(
            @Parameter(description = "批次 ID", required = true) @PathVariable Long id) {
        return R.ok(closeService.detail(id));
    }

    @Operation(summary = "反结账",
            description = "原因必填、最多 100 字。只允许剥该账户的最后一期：批次内任一账户存在更晚的已结账区间会拒绝。"
                    + "反结账只把状态置为已重开并留痕，快照明细不删；重复反结账幂等返回当前批次。")
    @PostMapping("/{id}/reopen")
    public R<AccountCloseViews.Detail> reopen(
            @Parameter(description = "批次 ID", required = true) @PathVariable Long id,
            @Valid @RequestBody AccountCloseRequests.Reopen request) {
        return R.ok(closeService.reopen(id, request, operator()));
    }

    @Operation(summary = "结账单 CSV 导出",
            description = "一个账户一行、15 列（结账单号/区间/账户编码与名称/区间五数/五来源分项/天数）；"
                    + "不走 R<T>，直接落文件。")
    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> export(
            @Parameter(description = "批次 ID", required = true) @PathVariable Long id) {
        return CsvDownload.of(closeService.export(id), CsvDownload.stamped("account-close-" + id));
    }

    /** 操作人记到结账单上；拿不到登录名时落 system。 */
    private static String operator() {
        LoginContext.LoginUser user = LoginContext.get();
        if (user == null || user.username() == null || user.username().isBlank()) {
            return "system";
        }
        return user.username();
    }
}
