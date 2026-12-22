package com.yichen.mall.member.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.trade.dto.SignInRuleRequest;
import com.yichen.mall.trade.service.SignInService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端签到规则（仅 ADMIN）。
 */
@Tag(name = "管理端签到规则", description = "签到规则：读取与保存（单条生效，主数据式 upsert）")
@RestController
@RequestMapping("/api/admin/sign-in-rule")
public class AdminSignInRuleController {

    private final SignInService signInService;

    public AdminSignInRuleController(SignInService signInService) {
        this.signInService = signInService;
    }

    @Operation(summary = "读取签到规则",
            description = "返回 {id, name, basePoints, cycleDays, cycleBonus, sortNo, enabled, maxDailyPoints, "
                    + "previewText, todayCount, updatedAt}；表为空时 data 为 null。todayCount 为今日签到人数。")
    @GetMapping
    public R<Map<String, Object>> detail() {
        return R.ok(signInService.adminDetail());
    }

    @Operation(summary = "保存签到规则",
            description = "主数据式 upsert。name 1~32 字；basePoints / cycleBonus 各 0~10000 且不能同时为 0；"
                    + "cycleDays 1~30；enabled 只收 0/1。保存只影响之后的签到，历史签到快照不回刷。")
    @PutMapping
    public R<Map<String, Object>> save(@Valid @RequestBody SignInRuleRequest request) {
        return R.ok(signInService.adminSave(request));
    }
}
