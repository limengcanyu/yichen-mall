package com.yichen.mall.member.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.trade.service.SignInService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 买家前台 · 每日签到（M34，需会员令牌）。
 *
 * <p>签到算法全在交易域的 {@link SignInService}：会员模块只做「读当前登录会员 id」的薄壳。
 */
@RestController
@RequestMapping("/api/member/sign-in")
@Tag(name = "每日签到", description = "会员签到面板与签到（仅 MEMBER）")
public class MemberSignInController {

    private final SignInService signInService;

    public MemberSignInController(SignInService signInService) {
        this.signInService = signInService;
    }

    @Operation(summary = "签到面板",
            description = "返回 {rule, today, todaySigned, continuousDays, totalDays, todayPoints, nextPoints, "
                    + "nextBonusDays, monthSignedCount, monthDates}。continuousDays 在今天未签时取昨天的快照；"
                    + "nextPoints 是现在点一下能拿到的积分；monthDates 是当月已签日期。")
    @GetMapping
    public R<Map<String, Object>> view() {
        return R.ok(signInService.memberView(LoginContext.getUserId()));
    }

    @Operation(summary = "签到",
            description = "每人每天一次：算连续天数 → 落记录（唯一键兜底）→ 发积分（流水 type=6，只加余额不加成长值）。"
                    + "重复签到报「今天已经签到过了」；规则停用报「签到活动已关闭」。")
    @PostMapping
    public R<Map<String, Object>> sign() {
        return R.ok(signInService.sign(LoginContext.getUserId()));
    }
}
