package com.yichen.mall.replenish.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.replenish.dto.CashTransferRequests;
import com.yichen.mall.replenish.dto.CashTransferViews;
import com.yichen.mall.replenish.service.CashTransferService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端账户间转账 / 资金调拨（M74，仅 ADMIN）。
 *
 * <p>转账是资金账户的第五条腿（另四条：销售回款 / 采购付款 / 费用 / 期初）：<b>只是在自己几个账户之间搬钱</b>，
 * 转出减、转入增，因此「余额合计」不变。撤销只置状态：不删行、不写反向流水，两边余额自动回补。
 * 手续费本质是支出，请另登费用单，不挂在转账上。
 */
@Tag(name = "管理端账户间转账", description = "资金账户之间的内部调拨（提现/取现/存现）与撤销")
@RestController
@RequestMapping("/api/admin/cash-transfers")
public class AdminCashTransferController {

    private final CashTransferService transferService;

    public AdminCashTransferController(CashTransferService transferService) {
        this.transferService = transferService;
    }

    @Operation(summary = "转账列表",
            description = "区间按转账日期 [from, to] 左闭右闭、最长 366 天（缺省近 30 天）；"
                    + "关键字同时匹配转账单号 / 经办人 / 备注 / 两个账户名。合计只算有效转账，不受筛选影响；"
                    + "含已撤销行，撤销只在状态列标注。")
    @GetMapping
    public R<CashTransferViews.ListView> list(
            @Parameter(description = "区间起（含），yyyy-MM-dd，缺省近 30 天", example = "2026-11-30")
            @RequestParam(required = false) String from,
            @Parameter(description = "区间止（含），yyyy-MM-dd，缺省今天", example = "2026-12-29")
            @RequestParam(required = false) String to,
            @Parameter(description = "关键词：转账单号 / 经办人 / 备注 / 账户名，最多 32 字")
            @RequestParam(required = false) String keyword,
            @Parameter(description = "转出账户 ID") @RequestParam(required = false) Long fromAccountId,
            @Parameter(description = "转入账户 ID") @RequestParam(required = false) Long toAccountId,
            @Parameter(description = "状态：0 有效 / 1 已撤销，其它值回落全部") @RequestParam(required = false)
            String status,
            @Parameter(description = "页码，最小 1", example = "1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，1~100", example = "20") @RequestParam(defaultValue = "20")
            long pageSize) {
        return R.ok(transferService.list(from, to, keyword, fromAccountId, toAccountId, status, pageNo, pageSize));
    }

    @Operation(summary = "新建转账",
            description = "转出与转入账户必须存在且启用、不能是同一账户；金额必须大于 0、最多两位小数；"
                    + "转账日期不得晚于今天。不校验余额不足（钱已转出是事实，负余额页面标红）。"
                    + "一张单覆盖双边，全店余额合计不变。单号 ZZ+yyyyMMdd+6 位自动生成，撞号顺延。")
    @PostMapping
    public R<CashTransferViews.Row> create(@Valid @RequestBody CashTransferRequests.Save request) {
        return R.ok(transferService.create(request));
    }

    @Operation(summary = "撤销转账",
            description = "原因必填、最多 100 字。撤销是 0 → 1 条件更新：不删行、不写反向流水，"
                    + "转出与转入两侧余额自动回补。重复撤销幂等返回当前单。已撤销不可编辑。")
    @PostMapping("/{id}/void")
    public R<CashTransferViews.Row> voidTransfer(
            @Parameter(description = "转账 ID", required = true) @PathVariable Long id,
            @Valid @RequestBody CashTransferRequests.Void request) {
        return R.ok(transferService.voidTransfer(id, request));
    }

    @Operation(summary = "转账详情",
            description = "单条转账（含两侧账户名称快照）+ 两个账户当前余额；账户已删则余额为 null。")
    @GetMapping("/{id}")
    public R<CashTransferViews.Detail> detail(
            @Parameter(description = "转账 ID", required = true) @PathVariable Long id) {
        return R.ok(transferService.detail(id));
    }
}
