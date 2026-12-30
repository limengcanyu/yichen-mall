package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.trade.dto.OrderInvoiceRequests;
import com.yichen.mall.trade.dto.OrderInvoiceViews;
import com.yichen.mall.trade.service.OrderInvoiceService;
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
 * 买家侧订单开票（M78，销项发票）。
 *
 * <p>与订单接口同一套身份口径：ADMIN / MEMBER / GUEST 都可访问，各自用 {@code userId} 隔离数据；
 * 归属校验在服务层（不是自己的单一律「订单不存在」）。
 */
@RestController
@RequestMapping("/api")
@Tag(name = "订单开票", description = "买家申请电子发票、查看当前申请与撤销（仅待开票）")
public class OrderInvoiceController {

    private final OrderInvoiceService orderInvoiceService;

    public OrderInvoiceController(OrderInvoiceService orderInvoiceService) {
        this.orderInvoiceService = orderInvoiceService;
    }

    @Operation(summary = "申请开票",
            description = "仅本人在「已支付 / 已发货 / 已完成」的订单可申请，金额由服务端按实付净额"
                    + "（pay_amount − refunded_amount − refunded_freight）重算并快照；一张订单同时最多一张"
                    + "待开票或已开票的申请，驳回/撤销后可重新申请")
    @PostMapping("/orders/{orderId}/invoice")
    public R<OrderInvoiceViews.View> apply(@Parameter(description = "订单 ID") @PathVariable Long orderId,
                                           @Valid @RequestBody OrderInvoiceRequests.Apply request) {
        return R.ok(orderInvoiceService.apply(LoginContext.getUserId(), orderId, request));
    }

    @Operation(summary = "订单当前开票申请",
            description = "返回该订单「待开票 / 已开票」的申请，没有则 data 为 null；已驳回与已撤销不返回")
    @GetMapping("/orders/{orderId}/invoice")
    public R<OrderInvoiceViews.View> current(@Parameter(description = "订单 ID") @PathVariable Long orderId) {
        return R.ok(orderInvoiceService.current(LoginContext.getUserId(), orderId));
    }

    @Operation(summary = "我的开票记录", description = "按 id 倒序，可按状态过滤（含已驳回 / 已撤销）")
    @GetMapping("/order-invoices")
    public R<PageResult<OrderInvoiceViews.View>> page(
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，默认 20") @RequestParam(defaultValue = "20") long pageSize,
            @Parameter(description = "状态：0 待开票 1 已开票 2 已驳回 3 已撤销")
            @RequestParam(required = false) Integer status) {
        return R.ok(orderInvoiceService.pageMine(LoginContext.getUserId(), status, pageNo, pageSize));
    }

    @Operation(summary = "撤销开票申请", description = "仅待开票可撤销；撤销后买家可按当前净额重新申请")
    @PostMapping("/order-invoices/{id}/cancel")
    public R<OrderInvoiceViews.View> cancel(@Parameter(description = "申请 ID") @PathVariable Long id) {
        return R.ok(orderInvoiceService.cancel(LoginContext.getUserId(), id));
    }
}
