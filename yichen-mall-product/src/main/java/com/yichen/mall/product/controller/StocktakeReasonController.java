package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.product.dto.StocktakeRequests;
import com.yichen.mall.product.dto.StocktakeViews;
import com.yichen.mall.product.service.StocktakeReasonService;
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

import java.util.List;

/**
 * 管理端盘点差异原因字典（M64，仅 ADMIN）。
 *
 * <p>字典是主数据：<b>只启停、不删除</b>；{@code code} 创建后不可改，
 * {@code name} 改名即时反映到历史归因统计（明细只存 code，不落名称快照）。
 */
@Tag(name = "盘点差异原因", description = "盘点差异原因字典的查询、新增、编辑与启停（不分页，字典不支持删除）")
@RestController
@RequestMapping("/api/admin/stocktake-reasons")
public class StocktakeReasonController {

    private final StocktakeReasonService stocktakeReasonService;

    public StocktakeReasonController(StocktakeReasonService stocktakeReasonService) {
        this.stocktakeReasonService = stocktakeReasonService;
    }

    @Operation(summary = "差异原因列表",
            description = "含停用项，按 sort_no、id 升序；direction 非空时只返回适用该方向的项（通用项恒在）。")
    @GetMapping
    public R<List<StocktakeViews.ReasonView>> list(
            @Parameter(description = "适用方向：1 盘盈 2 盘亏 3 两者，空为全部", example = "2")
            @RequestParam(required = false) Integer direction) {
        return R.ok(stocktakeReasonService.list(direction));
    }

    @Operation(summary = "新增差异原因",
            description = "code 必填、去空白转大写后唯一（创建后不可改）；name 2~16 字；direction 缺省 3 通用；"
                    + "sortNo 缺省 10（0~9999）；新增项默认启用。")
    @PostMapping
    public R<StocktakeViews.ReasonView> create(@Valid @RequestBody StocktakeRequests.ReasonSave request) {
        return R.ok(stocktakeReasonService.create(request));
    }

    @Operation(summary = "编辑差异原因",
            description = "可改 name / direction / sortNo / remark；code 传了也不改（改码等于历史统计换键）。"
                    + "改名即时反映到历史归因统计。")
    @PutMapping("/{id}")
    public R<StocktakeViews.ReasonView> update(
            @Parameter(description = "字典 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody StocktakeRequests.ReasonSave request) {
        return R.ok(stocktakeReasonService.update(id, request));
    }

    @Operation(summary = "启停差异原因",
            description = "停用后新归因不可选，历史归因行仍按编码展示原名；字典不支持删除。")
    @PutMapping("/{id}/status")
    public R<Void> updateStatus(
            @Parameter(description = "字典 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody StocktakeRequests.ReasonStatus request) {
        stocktakeReasonService.updateStatus(id, request.enabled());
        return R.ok();
    }
}
