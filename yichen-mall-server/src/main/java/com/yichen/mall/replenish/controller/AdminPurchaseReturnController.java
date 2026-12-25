package com.yichen.mall.replenish.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.replenish.dto.PurchaseReturnRequests;
import com.yichen.mall.replenish.dto.PurchaseReturnViews;
import com.yichen.mall.replenish.service.PurchaseReturnService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * 管理端采购退货（M59，仅 ADMIN）。
 *
 * <p>退货单只因「到货拒收」而生：从补货单的可退清单里挑行填件数，建单后确认已退或取消。
 * <b>不动库存、不写库存流水</b>——拒收件从未入库，退货是纯单据流。
 */
@Tag(name = "管理端采购退货", description = "拒收件退供应商：可退清单、建单、确认已退、取消")
@RestController
@RequestMapping("/api/admin/purchase-returns")
public class AdminPurchaseReturnController {

    private final PurchaseReturnService purchaseReturnService;

    public AdminPurchaseReturnController(PurchaseReturnService purchaseReturnService) {
        this.purchaseReturnService = purchaseReturnService;
    }

    @Operation(summary = "退货单列表",
            description = "按 id 倒序；status 0 待退货 / 1 已退货 / 2 已取消，不传为全部；"
                    + "keyword 同时匹配退货单号与补货单号；from/to 均为日期且 to 含当天。")
    @GetMapping
    public R<PageResult<PurchaseReturnViews.ReturnView>> list(
            @Parameter(description = "状态：0 待退货 / 1 已退货 / 2 已取消") @RequestParam(required = false) Integer status,
            @Parameter(description = "来源补货单 ID") @RequestParam(required = false) Long orderId,
            @Parameter(description = "供应商 ID") @RequestParam(required = false) Long supplierId,
            @Parameter(description = "关键词：退货单号 / 补货单号，最多 32 字") @RequestParam(required = false) String keyword,
            @Parameter(description = "创建日期起（含）") @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = "创建日期止（含）") @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @Parameter(description = "页码，最小 1", example = "1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，1~100", example = "10") @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(purchaseReturnService.list(status, orderId, supplierId, keyword, from, to, pageNo, pageSize));
    }

    @Operation(summary = "退货单详情",
            description = "单据头 + 明细（来源到货单号、SKU、该批拒收数与本次退数）；单据不存在报业务错误。")
    @GetMapping("/{id}")
    public R<PurchaseReturnViews.ReturnDetailView> detail(
            @Parameter(description = "退货单ID") @PathVariable Long id) {
        return R.ok(purchaseReturnService.detail(id));
    }

    @Operation(summary = "补货单的可退清单",
            description = "按到货明细行返回「这批拒收还剩多少可退」，只出可退大于 0 的行；建单时用它挑行填件数。")
    @GetMapping("/returnable")
    public R<List<PurchaseReturnViews.ReturnableRow>> returnable(
            @Parameter(description = "补货单ID", required = true) @RequestParam Long orderId) {
        return R.ok(purchaseReturnService.returnable(orderId));
    }

    @Operation(summary = "建退货单",
            description = "从某补货单的到货拒收件建单：每行件数不得超过该批可退量（并发由条件 UPDATE 守），"
                    + "同一到货行只能填一次、最多 50 行；原因必填 ≤100 字。建单不改库存、不写库存流水。")
    @PostMapping
    public R<PurchaseReturnViews.CreateResult> create(@Valid @RequestBody PurchaseReturnRequests.Create request) {
        return R.ok(purchaseReturnService.create(request, operator()));
    }

    @Operation(summary = "确认已退",
            description = "0 待退货 → 1 已退货，写确认人与时间；重复确认幂等返回当前单，其它状态报业务错误。")
    @PostMapping("/{id}/confirm")
    public R<PurchaseReturnViews.ReturnView> confirm(
            @Parameter(description = "退货单ID") @PathVariable Long id) {
        return R.ok(purchaseReturnService.confirm(id, operator()));
    }

    @Operation(summary = "取消退货单",
            description = "0 待退货 → 2 已取消，同时把已退件数释放回可退额度；已退货不可取消（货已出门）。")
    @PostMapping("/{id}/cancel")
    public R<PurchaseReturnViews.ReturnView> cancel(
            @Parameter(description = "退货单ID") @PathVariable Long id) {
        return R.ok(purchaseReturnService.cancel(id, operator()));
    }

    /** 操作人记到退货单上；拿不到登录名时落 system。 */
    private static String operator() {
        LoginContext.LoginUser user = LoginContext.get();
        if (user == null || user.username() == null || user.username().isBlank()) {
            return "system";
        }
        return user.username();
    }
}
