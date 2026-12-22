package com.yichen.mall.comment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 提交评价结果（M33）：评价 ID + 本次实际发放的评价奖励积分。
 */
@Schema(description = "提交评价结果")
public class CommentCreateResult {

    @Schema(description = "新评价 ID", example = "128")
    private Long id;

    @Schema(description = "本次发放的评价奖励积分：0 表示未奖励（游客 / 规则停用 / 奖励为 0）", example = "30")
    private Integer rewardPoints;

    public CommentCreateResult() {
    }

    public CommentCreateResult(Long id, Integer rewardPoints) {
        this.id = id;
        this.rewardPoints = rewardPoints;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Integer getRewardPoints() {
        return rewardPoints;
    }

    public void setRewardPoints(Integer rewardPoints) {
        this.rewardPoints = rewardPoints;
    }
}
