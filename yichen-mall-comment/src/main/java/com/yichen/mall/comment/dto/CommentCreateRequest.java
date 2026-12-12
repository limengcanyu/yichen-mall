package com.yichen.mall.comment.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 提交评价请求。
 */
public class CommentCreateRequest {

    /** 订单明细 ID：评价挂在明细上，一条明细只能评一次 */
    @NotNull(message = "订单明细不能为空")
    private Long orderItemId;

    @NotNull(message = "请先打分")
    @Min(value = 1, message = "评分范围为 1~5")
    @Max(value = 5, message = "评分范围为 1~5")
    private Integer score;

    @Size(max = 500, message = "评价内容最多 500 字")
    private String content;

    /** 最多 3 张，元素为上传接口返回的 URL */
    @Size(max = 3, message = "最多上传 3 张图片")
    private List<String> images;

    private Boolean anonymous;

    public Long getOrderItemId() {
        return orderItemId;
    }

    public void setOrderItemId(Long orderItemId) {
        this.orderItemId = orderItemId;
    }

    public Integer getScore() {
        return score;
    }

    public void setScore(Integer score) {
        this.score = score;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public List<String> getImages() {
        return images;
    }

    public void setImages(List<String> images) {
        this.images = images;
    }

    public Boolean getAnonymous() {
        return anonymous;
    }

    public void setAnonymous(Boolean anonymous) {
        this.anonymous = anonymous;
    }
}
