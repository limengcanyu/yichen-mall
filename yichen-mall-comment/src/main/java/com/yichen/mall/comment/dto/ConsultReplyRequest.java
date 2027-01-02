package com.yichen.mall.comment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 管理端回复商品咨询（M94）。
 *
 * <p>回复不可修改：提交即定稿，改口会让买家收到的站内通知与页面内容对不上。
 */
@Schema(description = "管理端回复商品咨询")
public class ConsultReplyRequest {

    @Schema(description = "回复正文：1~1000 字", example = "175 / 65kg 建议 M 码，L 码会略松",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "回复内容不能为空")
    @Size(max = 1000, message = "回复最多 1000 字")
    private String content;

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }
}
