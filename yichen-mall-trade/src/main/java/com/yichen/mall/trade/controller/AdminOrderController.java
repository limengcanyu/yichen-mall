package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.trade.dto.ShipRequest;
import com.yichen.mall.trade.service.OrderService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端订单接口。
 */
@RestController
@RequestMapping("/api/admin/orders")
public class AdminOrderController {

    private final OrderService orderService;

    public AdminOrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    /** 管理端订单列表：全量，覆盖游客与会员订单。 */
    @GetMapping
    public R<PageResult<Map<String, Object>>> page(
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) String orderNo) {
        return R.ok(orderService.adminPage(pageNo, pageSize, status, orderNo));
    }

    /** 管理端订单详情：不校验买家归属。 */
    @GetMapping("/{id}")
    public R<Map<String, Object>> detail(@PathVariable Long id) {
        return R.ok(orderService.adminDetail(id));
    }

    /** 管理端取消订单：不校验买家归属。 */
    @PutMapping("/{id}/cancel")
    public R<Void> cancel(@PathVariable Long id) {
        orderService.adminCancel(id);
        return R.ok();
    }

    /** 发货：已支付 → 已发货，必须登记承运商与运单号 */
    @PutMapping("/{id}/ship")
    public R<Void> ship(@PathVariable Long id,
                        @RequestBody(required = false) ShipRequest request) {
        orderService.ship(id, request);
        return R.ok();
    }
}
