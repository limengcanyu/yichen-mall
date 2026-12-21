package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.trade.service.MemberLevelService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 买家侧会员等级权益（M32）：公开可看，H5「会员权益」展示用。
 */
@RestController
@RequestMapping("/api/mall/member-levels")
@Tag(name = "会员等级", description = "会员等级权益（公开）")
public class MemberLevelController {

    private final MemberLevelService memberLevelService;

    public MemberLevelController(MemberLevelService memberLevelService) {
        this.memberLevelService = memberLevelService;
    }

    @Operation(summary = "会员等级权益",
            description = "公开接口：只返回启用档位，按成长值门槛升序，含「成长值满 1000 · 1.2 倍积分」文案")
    @GetMapping
    public R<List<Map<String, Object>>> mallList() {
        return R.ok(memberLevelService.mallList());
    }
}
