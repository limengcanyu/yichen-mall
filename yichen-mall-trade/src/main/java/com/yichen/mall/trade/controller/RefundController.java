package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.trade.dto.RefundApplyRequest;
import com.yichen.mall.trade.service.RefundService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 买家售后退款接口。
 *
 * <p>整单退款：申请后订单进入「退款中」，商家审核通过才退款到账；
 * 一个订单同一时刻只允许一张待审核退款单。
 */
@RestController
@Tag(name = "买家-售后", description = "整单退款：申请、查询、撤销（会员与游客通用，按 userId 隔离）")
public class RefundController {

    private final RefundService refundService;

    public RefundController(RefundService refundService) {
        this.refundService = refundService;
    }

    @PostMapping("/api/orders/{id}/refund")
    @Operation(summary = "申请整单退款",
            description = "可申请状态：已支付 / 已发货 / 已完成。金额恒等于订单实付金额，"
                    + "由服务端取值；申请成功后订单状态变为「退款中」(5)，等待商家审核。"
                    + "已有待审核退款单时返回业务错误。")
    public R<Map<String, Object>> apply(
            @Parameter(description = "订单 ID", example = "100") @PathVariable Long id,
            @Valid @RequestBody RefundApplyRequest request) {
        return R.ok(refundService.apply(LoginContext.getUserId(), id, request));
    }

    @GetMapping("/api/orders/{id}/refund")
    @Operation(summary = "查询订单的退款单",
            description = "返回该订单最近一条退款单，从未申请过时 data 为 null。")
    public R<Map<String, Object>> detailByOrder(
            @Parameter(description = "订单 ID", example = "100") @PathVariable Long id) {
        return R.ok(refundService.detailByOrder(LoginContext.getUserId(), id));
    }

    @PutMapping("/api/refunds/{id}/cancel")
    @Operation(summary = "撤销退款申请",
            description = "仅待审核状态可撤销；撤销后订单回退到申请前状态（已支付/已发货/已完成），"
                    + "不退款、不回补库存。")
    public R<Void> cancel(
            @Parameter(description = "退款单 ID", example = "1") @PathVariable Long id) {
        refundService.cancel(LoginContext.getUserId(), id);
        return R.ok();
    }
}
