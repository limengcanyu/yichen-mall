package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.trade.dto.ShipRequest;
import com.yichen.mall.trade.service.LogisticsTraceService;
import com.yichen.mall.trade.service.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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
@Tag(name = "管理端订单", description = "订单查询、发货（含拆包裹）、取消与物流轨迹")

public class AdminOrderController {

    private final OrderService orderService;
    private final LogisticsTraceService logisticsTraceService;

    public AdminOrderController(OrderService orderService, LogisticsTraceService logisticsTraceService) {
        this.orderService = orderService;
        this.logisticsTraceService = logisticsTraceService;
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

    @Operation(summary = "管理端订单物流轨迹", description = "不限买家归属；按包裹返回节点，读时懒同步")
    @GetMapping("/{id}/traces")
    public R<Map<String, Object>> traces(@Parameter(description = "订单 ID") @PathVariable Long id) {
        return R.ok(logisticsTraceService.adminTraces(id));
    }

    @Operation(summary = "手动同步物流轨迹",
            description = "忽略 10 分钟节流强制拉渠道；已签收包裹仍跳过。返回最新轨迹与 added（本次新增节点数）")
    @PostMapping("/{id}/traces/sync")
    public R<Map<String, Object>> syncTraces(@Parameter(description = "订单 ID") @PathVariable Long id) {
        return R.ok(logisticsTraceService.syncAll(id));
    }
}
