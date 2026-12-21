package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.trade.dto.MemberLevelRequest;
import com.yichen.mall.trade.dto.MemberLevelStatusRequest;
import com.yichen.mall.trade.service.MemberLevelService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 管理端会员等级（M32）：列表、新建、编辑、启停。
 *
 * <p>不提供删除：档位停用即可，历史订单的倍率结果已落积分流水，不受后续改档影响。
 */
@RestController
@RequestMapping("/api/admin/member-levels")
@Tag(name = "管理端-会员等级", description = "会员等级模板的维护（仅 ADMIN）")
public class AdminMemberLevelController {

    private final MemberLevelService memberLevelService;

    public AdminMemberLevelController(MemberLevelService memberLevelService) {
        this.memberLevelService = memberLevelService;
    }

    @Operation(summary = "会员等级列表",
            description = "含停用项，按成长值门槛升序；带「默认档位 / 成长值满 X · N 倍积分」文案")
    @GetMapping
    public R<List<Map<String, Object>>> list() {
        return R.ok(memberLevelService.adminList());
    }

    @Operation(summary = "新建会员等级",
            description = "编码保存转大写；成长值门槛不可与其它档位重复；积分倍率需在 (0,10]")
    @PostMapping
    public R<Long> create(@Valid @RequestBody MemberLevelRequest request) {
        return R.ok(memberLevelService.create(request));
    }

    @Operation(summary = "编辑会员等级",
            description = "整体覆盖编码/名称/门槛/倍率/排序；改门槛后全部会员等级立即按新口径重算")
    @PutMapping("/{id}")
    public R<Void> update(@PathVariable Long id, @Valid @RequestBody MemberLevelRequest request) {
        memberLevelService.update(id, request);
        return R.ok(null);
    }

    @Operation(summary = "启停会员等级",
            description = "只动开关；停用最后一档启用中的等级会被拒绝（否则所有会员都没有等级与倍率）")
    @PutMapping("/{id}/status")
    public R<Void> updateStatus(@PathVariable Long id, @Valid @RequestBody MemberLevelStatusRequest request) {
        memberLevelService.updateStatus(id, request.getEnabled());
        return R.ok(null);
    }
}
