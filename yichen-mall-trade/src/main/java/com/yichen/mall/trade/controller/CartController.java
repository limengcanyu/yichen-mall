package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.trade.dto.CartItemRequest;
import com.yichen.mall.trade.service.CartService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 购物车接口（登录用户）。
 */
@Tag(name = "购物车", description = "Redis 存储的购物车，购物车按 userId 隔离；已下架/已删除的 SKU 以失效行返回")
@RestController
@RequestMapping("/api/cart")
public class CartController {

    private final CartService cartService;

    public CartController(CartService cartService) {
        this.cartService = cartService;
    }

    @Operation(summary = "我的购物车", description = "失效商品（下架/已删除）不自动删除，带 invalid=true 与 invalidReason 返回，由买家清理")
    @GetMapping
    public R<List<Map<String, Object>>> list() {
        return R.ok(cartService.list(LoginContext.getUserId()));
    }

    @Operation(summary = "加入购物车",
            description = "需登录（会员或游客令牌）。同 SKU 重复加入按数量累加，累加后按可售量封顶；商品下架/已删除/零可售时报业务错误")
    @PostMapping("/items")
    public R<Void> add(@Valid @RequestBody CartItemRequest request) {
        cartService.add(LoginContext.getUserId(), request);
        return R.ok();
    }

    @Operation(summary = "修改购物车数量",
            description = "按 skuId 覆盖数量（须大于 0）；超出可售量按可售量封顶，商品下架或已删除时报业务错误；"
                    + "购物车存 Redis，按 userId 隔离")
    @PutMapping("/items")
    public R<Void> update(@Valid @RequestBody CartItemRequest request) {
        cartService.updateQuantity(LoginContext.getUserId(), request.getSkuId(), request.getQuantity());
        return R.ok();
    }

    @Operation(summary = "移除购物车商品",
            description = "按 skuId 从当前账号购物车删除一行；该 sku 不在购物车时按成功返回（幂等）")
    @DeleteMapping("/items/{skuId}")
    public R<Void> remove(@PathVariable Long skuId) {
        cartService.remove(LoginContext.getUserId(), skuId);
        return R.ok();
    }

    @Operation(summary = "清理失效商品", description = "删除当前购物车中全部已下架/已删除的 SKU，返回清理条数；有效商品不受影响")
    @DeleteMapping("/invalid")
    public R<Integer> clearInvalid() {
        return R.ok(cartService.clearInvalid(LoginContext.getUserId()));
    }

    @Operation(summary = "清空购物车", description = "删除当前账号购物车全部行（含失效商品），不影响订单与收藏")
    @DeleteMapping("/clear")
    public R<Void> clear() {
        cartService.clear(LoginContext.getUserId());
        return R.ok();
    }
}
