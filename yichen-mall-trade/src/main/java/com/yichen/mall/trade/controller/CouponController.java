package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.trade.service.CouponService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 买家侧优惠券接口（M22）：领券中心公开可看，领取与我的券需注册会员。
 */
@RestController
@RequestMapping("/api")
@Tag(name = "优惠券", description = "领券中心、我的券、结算可用券")
public class CouponController {

    private final CouponService couponService;

    public CouponController(CouponService couponService) {
        this.couponService = couponService;
    }

    @Operation(summary = "可领取的优惠券", description = "公开接口，只返回启用且未到期的模板；登录后附带 claimed（是否已领）")
    @GetMapping("/mall/coupons")
    public R<List<Map<String, Object>>> mallList() {
        return R.ok(couponService.mallList(memberIdOrNull()));
    }

    @Operation(summary = "领取优惠券", description = "每人每模板限领 1 张；未开始/已过期/领完/重复领取均返回业务错误")
    @PostMapping("/coupons/{id}/claim")
    public R<Map<String, Object>> claim(
            @Parameter(description = "优惠券模板 ID") @PathVariable Long id) {
        return R.ok(couponService.claim(requireMember(), id));
    }

    @Operation(summary = "我的优惠券", description = "按状态过滤：0 未使用 / 1 已使用 / 2 已过期；查询前先懒过期")
    @GetMapping("/coupons/mine")
    public R<List<Map<String, Object>>> mine(
            @Parameter(description = "券状态：0 未使用 1 已使用 2 已过期，留空返回全部")
            @RequestParam(required = false) Integer status) {
        return R.ok(couponService.mine(LoginContext.getUserId(), status));
    }

    @Operation(summary = "结算可用券",
            description = "按订单商品总额判断门槛，返回 usable / reason / discount，供结算页展示；"
                    + "传 promotionAmount 时折扣额按「商品额 − 活动减免」封顶（M30）")
    @GetMapping("/coupons/usable")
    public R<List<Map<String, Object>>> usable(
            @Parameter(description = "订单商品总额，用于判断门槛与试算优惠", example = "3999.00")
            @RequestParam(required = false) BigDecimal amount,
            @Parameter(description = "已命中的满减活动减免额，缺省 0", example = "30.00")
            @RequestParam(required = false) BigDecimal promotionAmount) {
        Long userId = LoginContext.getUserId();
        return R.ok(userId == null ? List.of() : couponService.usable(userId, amount, promotionAmount));
    }

    private Long memberIdOrNull() {
        Long userId = LoginContext.getUserId();
        return "MEMBER".equals(LoginContext.getRole()) ? userId : null;
    }

    private Long requireMember() {
        Long userId = LoginContext.getUserId();
        if (userId == null || !"MEMBER".equals(LoginContext.getRole())) {
            throw new BizException("请先登录会员后再领取优惠券");
        }
        return userId;
    }
}
