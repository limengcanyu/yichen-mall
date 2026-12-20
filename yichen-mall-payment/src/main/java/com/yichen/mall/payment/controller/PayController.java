package com.yichen.mall.payment.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.payment.dto.PaymentCreateRequest;
import com.yichen.mall.payment.service.DiffPayNotifyService;
import com.yichen.mall.payment.service.PaymentService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 支付接口。
 *
 * <p>用户侧：创建支付单、确认支付（模拟）、查询支付单。
 * 渠道侧：{@code /api/payments/notify/**} 为异步回调 webhook（拦截器放行）。
 */
@RestController
public class PayController {

    private final PaymentService paymentService;
    private final DiffPayNotifyService diffPayNotifyService;

    public PayController(PaymentService paymentService,
                         DiffPayNotifyService diffPayNotifyService) {
        this.paymentService = paymentService;
        this.diffPayNotifyService = diffPayNotifyService;
    }

    /** 创建支付单：校验订单 → 渠道预下单，返回支付参数 */
    @PostMapping("/api/payments")
    public R<Map<String, Object>> create(@Valid @RequestBody PaymentCreateRequest request) {
        return R.ok(paymentService.createPayment(LoginContext.getUserId(),
                request.getOrderId(), request.getChannel()));
    }

    /** 确认支付（模拟渠道手动确认，仅允许确认本人支付单） */
    @PostMapping("/api/payments/{payNo}/confirm")
    public R<Map<String, Object>> confirm(@PathVariable String payNo) {
        return R.ok(paymentService.confirmByUser(LoginContext.getUserId(), payNo,
                "{\"payNo\":\"" + payNo + "\",\"source\":\"manual-confirm\"}"));
    }

    /** 支付单详情 */
    @GetMapping("/api/payments/{payNo}")
    public R<Map<String, Object>> detail(@PathVariable String payNo) {
        return R.ok(paymentService.getByPayNo(LoginContext.getUserId(), payNo));
    }

    /** 渠道异步回调 webhook（放行鉴权，渠道自行验签） */
    @PostMapping("/api/payments/notify/{channel}")
    public String notify(@PathVariable String channel, @RequestBody String callbackBody) {
        return paymentService.handleNotify(channel, callbackBody);
    }

    /** 换货补款回调：路径在 /api/payments/notify/** 下，同样走渠道验签 */
    @PostMapping("/api/payments/notify/diff/{channel}")
    public String diffPayNotify(@PathVariable String channel, @RequestBody String callbackBody) {
        return diffPayNotifyService.handle(channel, callbackBody);
    }

    /** 模拟支付快捷通道（保留 M2 的旧入口，内部走完整支付单流程） */
    @PutMapping("/api/orders/{orderId}/pay")
    public R<Map<String, Object>> mockPay(@PathVariable Long orderId) {
        return R.ok(paymentService.mockPay(LoginContext.getUserId(), orderId));
    }
}
