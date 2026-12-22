package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.trade.service.PointExchangeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 买家侧积分兑换优惠券接口（M35）：列表公开可看，兑换需注册会员。
 */
@RestController
@RequestMapping("/api")
@Tag(name = "积分兑换优惠券", description = "积分兑券列表与兑换")
public class PointExchangeController {

    private final PointExchangeService pointExchangeService;

    public PointExchangeController(PointExchangeService pointExchangeService) {
        this.pointExchangeService = pointExchangeService;
    }

    @Operation(summary = "积分兑券列表",
            description = "公开接口：只返回启用配置 + 在发放期内的启用券；登录后附带 owned（是否已持有该券），"
                    + "soldOut=true 表示券已被领完（仍展示但不可兑）")
    @GetMapping("/mall/point-exchanges")
    public R<List<Map<String, Object>>> mallList() {
        Long userId = LoginContext.getUserId();
        return R.ok(pointExchangeService.mallList("MEMBER".equals(LoginContext.getRole()) ? userId : null));
    }

    @Operation(summary = "用积分兑换优惠券",
            description = "每人每券 1 张（与领券中心共享额度）；积分不足 / 已持有 / 券已领完均返回业务错误且不扣分")
    @PostMapping("/point-exchanges/{id}/exchange")
    public R<Map<String, Object>> exchange(
            @Parameter(description = "兑换配置 ID") @PathVariable Long id) {
        Long userId = LoginContext.getUserId();
        if (userId == null || !"MEMBER".equals(LoginContext.getRole())) {
            throw new BizException("请先登录会员后再兑换");
        }
        return R.ok(pointExchangeService.exchange(userId, id));
    }
}
