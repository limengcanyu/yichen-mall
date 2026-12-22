package com.yichen.mall.member.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.member.dto.MemberAddressRequest;
import com.yichen.mall.member.entity.MemberAddress;
import com.yichen.mall.member.service.MemberAddressService;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "收货地址簿", description = "会员收货地址的增删改查与默认地址，需 MEMBER 令牌")
@RestController
@RequestMapping("/api/member/addresses")
public class MemberAddressController {

    private final MemberAddressService addressService;

    public MemberAddressController(MemberAddressService addressService) {
        this.addressService = addressService;
    }

    @Operation(summary = "地址列表",
            description = "只返回当前会员自己的地址，默认地址排在首位、其余按 id 倒序")
    @GetMapping
    public R<List<MemberAddress>> list() {
        return R.ok(addressService.list(LoginContext.getUserId()));
    }

    @Operation(summary = "新增地址",
            description = "请求体校验收件人、手机号、省市区与详细地址；首个地址自动置为默认；返回落库后的地址")
    @PostMapping
    public R<MemberAddress> create(@Valid @RequestBody MemberAddressRequest request) {
        return R.ok(addressService.create(LoginContext.getUserId(), request));
    }

    @Operation(summary = "修改地址",
            description = "只能改自己的地址，越权按不存在处理；返回更新后的地址")
    @PutMapping("/{id}")
    public R<MemberAddress> update(@PathVariable Long id,
                                   @Valid @RequestBody MemberAddressRequest request) {
        return R.ok(addressService.update(LoginContext.getUserId(), id, request));
    }

    @Operation(summary = "删除地址",
            description = "只能删自己的地址；逻辑删除，已被历史订单引用的地址不影响订单快照")
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        addressService.delete(LoginContext.getUserId(), id);
        return R.ok();
    }

    @Operation(summary = "设为默认地址",
            description = "同一会员只允许一个默认地址：事务内先把其余地址置为非默认，再置本位；返回该地址")
    @PutMapping("/{id}/default")
    public R<MemberAddress> setDefault(@PathVariable Long id) {
        return R.ok(addressService.setDefault(LoginContext.getUserId(), id));
    }
}
