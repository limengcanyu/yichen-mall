package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.trade.dto.CartItemRequest;
import com.yichen.mall.trade.service.CartService;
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
@RestController
@RequestMapping("/api/cart")
public class CartController {

    private final CartService cartService;

    public CartController(CartService cartService) {
        this.cartService = cartService;
    }

    @GetMapping
    public R<List<Map<String, Object>>> list() {
        return R.ok(cartService.list(LoginContext.getUserId()));
    }

    @PostMapping("/items")
    public R<Void> add(@Valid @RequestBody CartItemRequest request) {
        cartService.add(LoginContext.getUserId(), request);
        return R.ok();
    }

    @PutMapping("/items")
    public R<Void> update(@Valid @RequestBody CartItemRequest request) {
        cartService.updateQuantity(LoginContext.getUserId(), request.getSkuId(), request.getQuantity());
        return R.ok();
    }

    @DeleteMapping("/items/{skuId}")
    public R<Void> remove(@PathVariable Long skuId) {
        cartService.remove(LoginContext.getUserId(), skuId);
        return R.ok();
    }

    @DeleteMapping("/clear")
    public R<Void> clear() {
        cartService.clear(LoginContext.getUserId());
        return R.ok();
    }
}
