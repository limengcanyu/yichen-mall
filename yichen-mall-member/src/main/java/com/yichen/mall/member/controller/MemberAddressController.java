package com.yichen.mall.member.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.member.dto.MemberAddressRequest;
import com.yichen.mall.member.entity.MemberAddress;
import com.yichen.mall.member.service.MemberAddressService;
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

/**
 * 买家前台 · 收货地址簿（需会员令牌）。
 */
@RestController
@RequestMapping("/api/member/addresses")
public class MemberAddressController {

    private final MemberAddressService addressService;

    public MemberAddressController(MemberAddressService addressService) {
        this.addressService = addressService;
    }

    @GetMapping
    public R<List<MemberAddress>> list() {
        return R.ok(addressService.list(LoginContext.getUserId()));
    }

    @PostMapping
    public R<MemberAddress> create(@Valid @RequestBody MemberAddressRequest request) {
        return R.ok(addressService.create(LoginContext.getUserId(), request));
    }

    @PutMapping("/{id}")
    public R<MemberAddress> update(@PathVariable Long id,
                                   @Valid @RequestBody MemberAddressRequest request) {
        return R.ok(addressService.update(LoginContext.getUserId(), id, request));
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        addressService.delete(LoginContext.getUserId(), id);
        return R.ok();
    }

    @PutMapping("/{id}/default")
    public R<MemberAddress> setDefault(@PathVariable Long id) {
        return R.ok(addressService.setDefault(LoginContext.getUserId(), id));
    }
}
