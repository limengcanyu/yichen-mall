package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.trade.dto.CouponCreateRequest;
import com.yichen.mall.trade.dto.CouponStatusRequest;
import com.yichen.mall.trade.dto.CouponUpdateRequest;
import com.yichen.mall.trade.service.CouponService;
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
 * 管理端优惠券接口（M22）。
 */
@RestController
@RequestMapping("/api/admin/coupons")
@Tag(name = "优惠券管理", description = "优惠券模板的新建、编辑、上下架与分页")
public class AdminCouponController {

    private final CouponService couponService;

    public AdminCouponController(CouponService couponService) {
        this.couponService = couponService;
    }

    @Operation(summary = "优惠券分页", description = "支持 status 与名称关键词过滤，按 ID 倒序")
    @GetMapping
    public R<PageResult<Map<String, Object>>> page(
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，默认 10") @RequestParam(defaultValue = "10") long pageSize,
            @Parameter(description = "状态：1 启用 0 停用") @RequestParam(required = false) Integer status,
            @Parameter(description = "券名称关键词") @RequestParam(required = false) String keyword) {
        return R.ok(couponService.adminPage(pageNo, pageSize, status, keyword));
    }

    @Operation(summary = "新建优惠券", description = "满减需 discountAmount>0 且不高于门槛；折扣需 0<discountRate<1；总量 1–100000")
    @PostMapping
    public R<Long> create(@RequestBody CouponCreateRequest request) {
        return R.ok(couponService.create(request));
    }

    @Operation(summary = "编辑优惠券", description = "类型不可改；发放总量不能小于已领取数；改有效期只影响之后领取的券")
    @PutMapping("/{id}")
    public R<Void> update(@Parameter(description = "模板 ID") @PathVariable Long id,
                          @RequestBody CouponUpdateRequest request) {
        couponService.update(id, request);
        return R.ok();
    }

    @Operation(summary = "优惠券上下架", description = "停用后不可领取，已领取的券仍可使用到到期时间")
    @PutMapping("/{id}/status")
    public R<Void> updateStatus(@Parameter(description = "模板 ID") @PathVariable Long id,
                                @RequestBody CouponStatusRequest request) {
        couponService.updateStatus(id, request.getStatus());
        return R.ok();
    }
}
