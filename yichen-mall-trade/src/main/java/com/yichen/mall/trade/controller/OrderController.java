package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.trade.dto.OrderCreateRequest;
import com.yichen.mall.trade.dto.OrderEstimateRequest;
import com.yichen.mall.trade.service.LogisticsTraceService;
import com.yichen.mall.trade.service.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "订单", description = "买家下单、支付、取消、确认收货、再来一单与售后入口")
public class OrderController {

    private final OrderService orderService;
    private final LogisticsTraceService logisticsTraceService;

    public OrderController(OrderService orderService, LogisticsTraceService logisticsTraceService) {
        this.orderService = orderService;
        this.logisticsTraceService = logisticsTraceService;
    }

    @Operation(summary = "提交订单",
            description = "需登录（会员或游客令牌）。按 SKU 选件下单：校验上下架与可售库存 → 锁库存 → 算价"
                    + "（满减 → 券 → 积分 → 运费）→ 落订单与明细快照 → 绑券；任一步失败整单回滚。返回订单 id 与订单号；"
                    + "游客带 pointsUsed 直接拒绝")
    @PostMapping
    public R<Map<String, Object>> create(@Valid @RequestBody OrderCreateRequest request) {
        return R.ok(orderService.create(LoginContext.getUserId(), request));
    }

    @Operation(summary = "结算试算",
            description = "与下单同一套校验与算价，返回 totalAmount / promotionAmount / couponAmount / "
                    + "freightAmount / payAmount 与 freightRule、promotionRule（含买家可见文案）；"
                    + "只读，不锁库存、不落库、不锁券。游客须带会话令牌")
    @PostMapping("/estimate")
    public R<Map<String, Object>> estimate(@Valid @RequestBody OrderEstimateRequest request) {
        return R.ok(orderService.estimate(LoginContext.getUserId(), request));
    }

    @Operation(summary = "我的订单分页",
            description = "支持按状态、是否有售后记录与关键词过滤；关键词同时匹配订单号与明细商品名（≤32 字）。"
                    + "待支付订单返回 payDeadline / payRemainSeconds 供倒计时，口径与自动关单一致")
    @GetMapping
    public R<PageResult<Map<String, Object>>> page(
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，默认 10") @RequestParam(defaultValue = "10") long pageSize,
            @Parameter(description = "订单状态：0 待支付 1 待发货 2 待收货 3 已完成 4 已取消 5 退款中 6 已退款")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "只看有售后记录的订单") @RequestParam(defaultValue = "false") boolean afterSale,
            @Parameter(description = "搜索关键词：订单号或商品名，≤32 字") @RequestParam(required = false)
            String keyword) {
        return R.ok(orderService.page(LoginContext.getUserId(), pageNo, pageSize, status, afterSale, keyword));
    }

    @Operation(summary = "订单详情", description = "含明细、包裹、售后与优惠券信息；另返回 timeoutMinutes（待支付超时分钟数）")
    @GetMapping("/{id}")
    public R<Map<String, Object>> detail(@Parameter(description = "订单 ID") @PathVariable Long id) {
        return R.ok(orderService.detail(LoginContext.getUserId(), id));
    }

    @Operation(summary = "再来一单", description = "把该订单明细加回购物车：下架/无库存的明细跳过并回报原因，"
            + "原数量超过可用库存时按可用库存加入；只写购物车，不锁库存、不建单、不用券")
    @PostMapping("/{id}/reorder")
    public R<Map<String, Object>> reorder(@Parameter(description = "订单 ID") @PathVariable Long id) {
        return R.ok(orderService.reorder(LoginContext.getUserId(), id));
    }

    @Operation(summary = "订单物流轨迹",
            description = "按包裹返回节点（最新在前）；读时懒同步，10 分钟内不重复拉渠道，已签收包裹不再拉。"
                    + "未发货返回空数组，历史订单（无包裹行）返回 legacy 占位包裹与空节点")
    @GetMapping("/{id}/traces")
    public R<Map<String, Object>> traces(@Parameter(description = "订单 ID") @PathVariable Long id) {
        return R.ok(logisticsTraceService.buyerTraces(LoginContext.getUserId(), id));
    }

    @Operation(summary = "取消订单",
            description = "需登录且订单属于自己。只允许「待支付」按实际状态流转取消；回补锁定库存、释放冻结积分、退回已锁券，"
                    + "销量不回退。并发下抢不到流转权的一方直接拒绝，不重复回补")
    @PutMapping("/{id}/cancel")
    public R<Void> cancel(@PathVariable Long id) {
        orderService.cancel(LoginContext.getUserId(), id);
        return R.ok();
    }

    /** 确认收货：已发货 → 已完成 */
    @Operation(summary = "确认收货",
            description = "需登录且订单属于自己。已发货 → 已完成，同一条条件更新原子写 `finish_time`；"
                    + "之后售后期限与「待收货」的自动确认都从该时间锚定")
    @PutMapping("/{id}/confirm")
    public R<Void> confirm(@PathVariable Long id) {
        orderService.confirm(LoginContext.getUserId(), id);
        return R.ok();
    }
}
