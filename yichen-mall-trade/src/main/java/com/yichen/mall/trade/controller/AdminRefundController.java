package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.trade.dto.RefundRejectRequest;
import com.yichen.mall.trade.service.RefundService;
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

import java.util.Map;

/**
 * 管理端退款审核接口。
 */
@RestController
@RequestMapping("/api/admin/refunds")
@Tag(name = "管理端-退款审核", description = "退款单列表、同意退款、拒绝退款（仅 ADMIN）")
public class AdminRefundController {

    private final RefundService refundService;

    public AdminRefundController(RefundService refundService) {
        this.refundService = refundService;
    }

    @GetMapping
    @Operation(summary = "退款单列表",
            description = "按 id 倒序分页；status 取 0 待审核 / 1 已退款 / 2 已拒绝 / 3 已撤销，"
                    + "orderNo 支持模糊匹配。")
    public R<PageResult<Map<String, Object>>> page(
            @Parameter(description = "退款单状态，空为全部", example = "0")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "订单号（模糊）") @RequestParam(required = false) String orderNo,
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(refundService.adminPage(status, orderNo, pageNo, pageSize));
    }

    @PostMapping("/{id}/approve")
    @Operation(summary = "同意退款",
            description = "渠道退款 → 回补 SKU 可用库存（写库存流水 REFUND）→ 订单转「已退款」(6)。"
                    + "退款渠道失败时整笔回滚，退款单保持待审核可重试；商品销量不回退。")
    public R<Void> approve(
            @Parameter(description = "退款单 ID", example = "1") @PathVariable Long id) {
        refundService.approve(id, operator());
        return R.ok();
    }

    @PostMapping("/{id}/reject")
    @Operation(summary = "拒绝退款",
            description = "必须填写拒绝理由；拒绝后订单回退到申请前状态，不退款、不回补库存。")
    public R<Void> reject(
            @Parameter(description = "退款单 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody RefundRejectRequest request) {
        refundService.reject(id, request, operator());
        return R.ok();
    }

    /** 审核人留痕：优先用户名，取不到时退化为 admin:userId。 */
    private String operator() {
        LoginContext.LoginUser user = LoginContext.get();
        if (user == null) {
            return "admin";
        }
        return user.username() == null || user.username().isBlank()
                ? "admin:" + user.userId() : user.username();
    }
}
