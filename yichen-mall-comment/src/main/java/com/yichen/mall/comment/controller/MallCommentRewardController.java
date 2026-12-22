package com.yichen.mall.comment.controller;

import com.yichen.mall.comment.service.CommentRewardRuleService;
import com.yichen.mall.common.api.R;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 评价奖励公开提示（买家前台，无需登录）。
 *
 * <p>路径挂在 {@code /api/mall/**} 下，与商品浏览接口共用鉴权白名单。
 */
@Tag(name = "评价奖励公开查询", description = "评价可得多少积分（免登录）")
@RestController
@RequestMapping("/api/mall/comment-reward")
public class MallCommentRewardController {

    private final CommentRewardRuleService rewardRuleService;

    public MallCommentRewardController(CommentRewardRuleService rewardRuleService) {
        this.rewardRuleService = rewardRuleService;
    }

    /** 评价奖励提示：无启用规则时 enabled=false、奖励全 0、text 为空串。 */
    @Operation(summary = "评价奖励提示",
            description = "返回 {enabled, basePoints, imagePoints, maxPoints, text}。奖励只按「是否带图」计算，"
                    + "不看评分；没有启用规则时 enabled=false 且 text 为空串，前端隐藏提示条。")
    @GetMapping
    public R<Map<String, Object>> view() {
        return R.ok(rewardRuleService.mallView());
    }
}
