package com.yichen.mall.comment.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 管理端修改评价显示状态。
 */
public class CommentStatusRequest {

    /** 1 显示 2 隐藏 */
    @NotNull(message = "状态不能为空")
    @Min(value = 1, message = "状态取值为 1 显示 / 2 隐藏")
    @Max(value = 2, message = "状态取值为 1 显示 / 2 隐藏")
    private Integer status;

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }
}
