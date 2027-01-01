package com.yichen.mall.replenish.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.replenish.dto.PrepaymentRequests;
import com.yichen.mall.replenish.dto.PrepaymentViews;
import com.yichen.mall.replenish.service.PrepaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端预付款退回单（M85，仅 ADMIN）。
 *
 * <p>这里只放<b>退回单自身</b>的动作（撤销）；「对某张预付单登记退回」与「看它的退回记录」挂在
 * {@link AdminPrepaymentController} 的 {@code /{id}/refunds} 上——因为退回的额度、日期区间、
 * 可退余额全部由预付单决定，路径带预付单 ID 才不会让调用方以为退回单是独立主体。
 */
@Tag(name = "管理端预付款退回", description = "撤销预付款退回单（额度归还预付单）")
@RestController
@RequestMapping("/api/admin/prepayment-refunds")
public class AdminPrepaymentRefundController {

    private final PrepaymentService prepaymentService;

    public AdminPrepaymentRefundController(PrepaymentService prepaymentService) {
        this.prepaymentService = prepaymentService;
    }

    @Operation(summary = "撤销预付款退回",
            description = "退回单置「已撤销」、预付单 refundedAmount 减回去，"
                    + "若原来整单已退回（状态 4）则回「1 有效」。原因必填 ≤100 字。"
                    + "重复撤销幂等返回当前单，不报错；不删除任何行（撤销痕迹要留给人看）。")
    @PostMapping("/{id}/void")
    public R<PrepaymentViews.Refund> voidRefund(
            @Parameter(description = "退回单 ID", required = true) @PathVariable Long id,
            @Valid @RequestBody PrepaymentRequests.RefundVoid request) {
        return R.ok(prepaymentService.voidRefund(id, request));
    }
}
