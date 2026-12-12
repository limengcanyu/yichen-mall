package com.yichen.mall.comment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 管理端回复评价。
 */
public class CommentReplyRequest {

    @NotBlank(message = "回复内容不能为空")
    @Size(max = 500, message = "回复最多 500 字")
    private String reply;

    public String getReply() {
        return reply;
    }

    public void setReply(String reply) {
        this.reply = reply;
    }
}
