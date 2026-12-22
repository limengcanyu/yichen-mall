package com.yichen.mall.member.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.trade.service.SignInService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 签到规则公开提示（买家前台，无需登录）。
 *
 * <p>路径在 {@code /api/mall/**} 下，但 {@code WebMvcConfig.PUBLIC_PATHS} 并未整体放行该前缀，
 * 具体条目必须单独加进白名单。
 */
@Tag(name = "签到规则公开查询", description = "每天签到可得多少积分（免登录）")
@RestController
@RequestMapping("/api/mall/sign-in")
public class MallSignInController {

    private final SignInService signInService;

    public MallSignInController(SignInService signInService) {
        this.signInService = signInService;
    }

    @Operation(summary = "签到规则提示",
            description = "返回 {enabled, basePoints, cycleDays, cycleBonus, maxDailyPoints, text}；"
                    + "规则停用或不存在时 enabled=false、数值全 0、text 为空串，前端隐藏签到入口。")
    @GetMapping("/rule")
    public R<Map<String, Object>> rule() {
        return R.ok(signInService.mallView());
    }
}
