package com.yichen.mall.replenish.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.replenish.dto.ExpenseRequests;
import com.yichen.mall.replenish.dto.ExpenseViews;
import com.yichen.mall.replenish.service.ExpenseService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端费用支出（M73，仅 ADMIN）。
 *
 * <p>费用是资金账户的第三条流出腿（另两条：采购付款与销售回款）。<b>撤销只置状态</b>：
 * 不删行、不写反向流水，账户余额随 {@code status = 0} 过滤自动回加；
 * <b>不动库存、不写 {@code pms_stock_log}</b>——费用与货无关。
 */
@Tag(name = "管理端费用支出", description = "非采购支出登记（房租/水电/工资/物流/办公/营销/其他）与撤销")
@RestController
@RequestMapping("/api/admin/expenses")
public class AdminExpenseController {

    private final ExpenseService expenseService;

    public AdminExpenseController(ExpenseService expenseService) {
        this.expenseService = expenseService;
    }

    @Operation(summary = "费用列表",
            description = "区间按费用发生日期 [from, to] 左闭右闭、最长 366 天（缺省近 30 天）；"
                    + "关键字同时匹配费用单号 / 经办人 / 备注。合计只算有效费用，不受筛选影响。"
                    + "含已撤销行，撤销只在状态列标注。")
    @GetMapping
    public R<ExpenseViews.ListView> list(
            @Parameter(description = "区间起（含），yyyy-MM-dd，缺省近 30 天", example = "2026-11-30")
            @RequestParam(required = false) String from,
            @Parameter(description = "区间止（含），yyyy-MM-dd，缺省今天", example = "2026-12-29")
            @RequestParam(required = false) String to,
            @Parameter(description = "关键词：费用单号 / 经办人 / 备注，最多 32 字") @RequestParam(required = false)
            String keyword,
            @Parameter(description = "科目：1 房租 / 2 水电 / 3 工资 / 4 物流 / 5 办公 / 6 营销 / 9 其他")
            @RequestParam(required = false) String category,
            @Parameter(description = "支出账户 ID") @RequestParam(required = false) Long accountId,
            @Parameter(description = "状态：0 有效 / 1 已撤销，其它值回落全部") @RequestParam(required = false)
            String status,
            @Parameter(description = "页码，最小 1", example = "1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，1~100", example = "20") @RequestParam(defaultValue = "20")
            long pageSize) {
        return R.ok(expenseService.list(from, to, keyword, category, accountId, status, pageNo, pageSize));
    }

    @Operation(summary = "登记费用",
            description = "金额必须大于 0、最多两位小数；科目只认内置 7 类；账户必须存在且启用（落名称快照）；"
                    + "费用发生日期不得晚于今天。单号 FX+yyyyMMdd+6 位自动生成，撞号顺延。")
    @PostMapping
    public R<ExpenseViews.Row> create(@Valid @RequestBody ExpenseRequests.Save request) {
        return R.ok(expenseService.create(request));
    }

    @Operation(summary = "编辑费用",
            description = "只允许改有效单：已撤销的费用不能编辑（要改请重新登记一张，账上留痕）。"
                    + "换账户会同步更新名称快照；经办人/备注传 null 即清空。")
    @PutMapping("/{id}")
    public R<ExpenseViews.Row> update(
            @Parameter(description = "费用 ID", required = true) @PathVariable Long id,
            @Valid @RequestBody ExpenseRequests.Save request) {
        return R.ok(expenseService.update(id, request));
    }

    @Operation(summary = "撤销费用",
            description = "原因必填、最多 100 字。撤销是 0 → 1 条件更新：不删行、不写反向流水，"
                    + "账户余额自动回加。重复撤销幂等返回当前单。")
    @PostMapping("/{id}/void")
    public R<ExpenseViews.Row> voidExpense(
            @Parameter(description = "费用 ID", required = true) @PathVariable Long id,
            @Valid @RequestBody ExpenseRequests.Void request) {
        return R.ok(expenseService.voidExpense(id, request));
    }

    @Operation(summary = "费用详情",
            description = "单条费用（含账户名称快照与撤销痕迹）。")
    @GetMapping("/{id}")
    public R<ExpenseViews.Row> detail(
            @Parameter(description = "费用 ID", required = true) @PathVariable Long id) {
        return R.ok(expenseService.detail(id));
    }
}
