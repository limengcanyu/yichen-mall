package com.yichen.trade.controller;

import com.yichen.common.api.PageResult;
import com.yichen.common.api.R;
import com.yichen.framework.security.LoginContext;
import com.yichen.trade.dto.OrderCreateRequest;
import com.yichen.trade.service.OrderService;
import jakarta.validation.Valid;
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
 * 订单接口（登录用户）。
 */
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    public R<Map<String, Object>> create(@Valid @RequestBody OrderCreateRequest request) {
        return R.ok(orderService.create(LoginContext.getUserId(), request));
    }

    @GetMapping
    public R<PageResult<Map<String, Object>>> page(
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(required = false) Integer status) {
        return R.ok(orderService.page(LoginContext.getUserId(), pageNo, pageSize, status));
    }

    @GetMapping("/{id}")
    public R<Map<String, Object>> detail(@PathVariable Long id) {
        return R.ok(orderService.detail(LoginContext.getUserId(), id));
    }

    /** 模拟支付（M3 接入真实支付后改造） */
    @PutMapping("/{id}/pay")
    public R<Void> pay(@PathVariable Long id) {
        orderService.pay(LoginContext.getUserId(), id);
        return R.ok();
    }

    @PutMapping("/{id}/cancel")
    public R<Void> cancel(@PathVariable Long id) {
        orderService.cancel(LoginContext.getUserId(), id);
        return R.ok();
    }

    /** 确认收货：已发货 → 已完成 */
    @PutMapping("/{id}/confirm")
    public R<Void> confirm(@PathVariable Long id) {
        orderService.confirm(LoginContext.getUserId(), id);
        return R.ok();
    }
}
