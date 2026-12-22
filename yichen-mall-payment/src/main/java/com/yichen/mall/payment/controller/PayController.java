package com.yichen.mall.payment.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.payment.dto.PaymentCreateRequest;
import com.yichen.mall.payment.service.DiffPayNotifyService;
import com.yichen.mall.payment.service.PaymentService;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "支付", description = "用户侧创建/确认/查询支付单与渠道异步回调；真实渠道未接入，当前只挂 MOCK 渠道")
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
    @Operation(summary = "创建支付单",
            description = "需登录（会员或游客令牌）。校验订单归属与状态（待支付）、渠道已注册；同订单已有待支付支付单则复用，避免重复堆积；"
                    + "返回 payNo、渠道类型与预下单参数。真实渠道未接入，channel 仅接受已注册的 MOCK")
    @PostMapping("/api/payments")
    public R<Map<String, Object>> create(@Valid @RequestBody PaymentCreateRequest request) {
        return R.ok(paymentService.createPayment(LoginContext.getUserId(),
                request.getOrderId(), request.getChannel()));
    }

    /** 确认支付（模拟渠道手动确认，仅允许确认本人支付单） */
    @Operation(summary = "确认支付（模拟）",
            description = "需登录，只能确认本人的支付单。走完整确认链路：幂等判断 → 订单待支付 → 条件更新抢占订单状态 → "
                    + "支付单条件更新为成功 → 冻结库存转正式扣减 → 积分结算。支付单已被并发推进到成功时幂等返回成功，不重复扣库存")
    @PostMapping("/api/payments/{payNo}/confirm")
    public R<Map<String, Object>> confirm(@PathVariable String payNo) {
        return R.ok(paymentService.confirmByUser(LoginContext.getUserId(), payNo,
                "{\"payNo\":\"" + payNo + "\",\"source\":\"manual-confirm\"}"));
    }

    /** 支付单详情 */
    @Operation(summary = "支付单详情",
            description = "需登录，只能查本人的支付单。返回 payNo、订单号、渠道、金额、状态（0 待支付 / 1 成功 / 2 失败 / 3 已关闭）与支付时间")
    @GetMapping("/api/payments/{payNo}")
    public R<Map<String, Object>> detail(@PathVariable String payNo) {
        return R.ok(paymentService.getByPayNo(LoginContext.getUserId(), payNo));
    }

    /** 渠道异步回调 webhook（放行鉴权，渠道自行验签） */
    @Operation(summary = "支付回调",
            description = "免鉴权（路径在 /api/payments/notify/** 放行清单内），验签在渠道实现内做：MOCK 签名覆盖 payNo|amount|timestamp|nonce；"
                    + "服务层再校验金额与订单一致、时间戳 300 秒窗口、nonce 去重（Redis SETNX）。返回纯文本 success / fail 供渠道重试判断")
    @PostMapping("/api/payments/notify/{channel}")
    public String notify(@PathVariable String channel, @RequestBody String callbackBody) {
        return paymentService.handleNotify(channel, callbackBody);
    }

    /** 换货补款回调：路径在 /api/payments/notify/** 下，同样走渠道验签 */
    @Operation(summary = "换货补款回调",
            description = "免鉴权，与支付回调同一验签与去重口径；命中补款单后按 `{refundNo}P` 0→1 条件更新置为已支付，"
                    + "不占退款额度、不改订单状态，之后再由商家补发把售后单推进到「待商家补发」")
    @PostMapping("/api/payments/notify/diff/{channel}")
    public String diffPayNotify(@PathVariable String channel, @RequestBody String callbackBody) {
        return diffPayNotifyService.handle(channel, callbackBody);
    }

    /** 模拟支付快捷通道（保留 M2 的旧入口，内部走完整支付单流程） */
    @Operation(summary = "模拟支付（兼容旧入口）",
            description = "需登录，只能支付本人的订单。保留 M2 的 `PUT /api/orders/{id}/pay` 旧入口，内部走完整支付单流程"
                    + "（建单 → 确认），不另走一套状态机；新代码请用 `POST /api/payments` + `POST /api/payments/{payNo}/confirm`")
    @PutMapping("/api/orders/{orderId}/pay")
    public R<Map<String, Object>> mockPay(@PathVariable Long orderId) {
        return R.ok(paymentService.mockPay(LoginContext.getUserId(), orderId));
    }
}
