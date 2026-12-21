package com.yichen.mall.member.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.trade.service.PointService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 买家前台 · 我的积分（M32，需会员令牌）。
 *
 * <p>余额、等级、进度与明细全部由交易域的 {@link PointService} 现算：
 * 会员模块只做「读当前登录会员 id」的薄壳，不复制积分算法。
 */
@RestController
@RequestMapping("/api/member/points")
@Tag(name = "我的积分", description = "会员积分余额、等级与明细（仅 MEMBER）")
public class MemberPointsController {

    private final PointService pointService;

    public MemberPointsController(PointService pointService) {
        this.pointService = pointService;
    }

    @Operation(summary = "我的积分总览",
            description = "余额 / 冻结 / 可用 / 成长值 / 当前等级与倍率 / 下一等级门槛与差额 / 进度百分比；"
                    + "等级按成长值与当前启用模板现算")
    @GetMapping
    public R<Map<String, Object>> view() {
        return R.ok(pointService.view(LoginContext.getUserId()));
    }

    @Operation(summary = "积分明细分页",
            description = "按 id 倒序；type 1 获取 2 抵扣 3 退回 4 扣回，留空或非法值返回全部")
    @GetMapping("/logs")
    public R<PageResult<Map<String, Object>>> logs(
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") long page,
            @Parameter(description = "每页条数，默认 20，最大 100") @RequestParam(defaultValue = "20") long size,
            @Parameter(description = "流水类型：1 获取 2 抵扣 3 退回 4 扣回") @RequestParam(required = false)
            Integer type) {
        return R.ok(pointService.logs(LoginContext.getUserId(), page, size, type));
    }
}
