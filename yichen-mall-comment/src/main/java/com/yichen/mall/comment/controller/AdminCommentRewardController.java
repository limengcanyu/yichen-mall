package com.yichen.mall.comment.controller;

import com.yichen.mall.comment.dto.CommentRewardRuleRequest;
import com.yichen.mall.comment.service.CommentRewardRuleService;
import com.yichen.mall.common.api.R;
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
 * 管理端评价奖励规则（仅 ADMIN）。
 */
@Tag(name = "管理端评价奖励", description = "评价奖励规则：读取与保存（单条生效，主数据式 upsert）")
@RestController
@RequestMapping("/api/admin/comment-reward-rule")
public class AdminCommentRewardController {

    private final CommentRewardRuleService rewardRuleService;

    public AdminCommentRewardController(CommentRewardRuleService rewardRuleService) {
        this.rewardRuleService = rewardRuleService;
    }

    /** 当前规则（含停用项）；没有记录时 data 为 null。 */
    @Operation(summary = "读取评价奖励规则",
            description = "返回 {id, name, basePoints, imagePoints, sortNo, enabled, maxPoints, previewText, updatedAt}；"
                    + "表为空时 data 为 null。")
    @GetMapping
    public R<Map<String, Object>> detail() {
        return R.ok(rewardRuleService.adminDetail());
    }

    /** 保存规则：没有记录时新建，有记录时覆盖；返回保存后的最新视图。 */
    @Operation(summary = "保存评价奖励规则",
            description = "主数据式 upsert。name 1~32 字；basePoints / imagePoints 各 0~10000 且不能同时为 0；"
                    + "enabled 只收 0/1。保存只影响之后的新评价，历史评价的 reward_points 快照不回刷。")
    @PutMapping
    public R<Map<String, Object>> save(@Valid @RequestBody CommentRewardRuleRequest request) {
        return R.ok(rewardRuleService.adminSave(request));
    }
}
