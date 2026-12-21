package com.yichen.mall.comment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/**
 * 管理端评价列表筛选条件（M27）。
 *
 * <p>全部字段可选，条件之间 AND；分页由 {@code pageNo/pageSize} 单独传。
 * Spring MVC 直接按同名查询参数绑定，日期用 {@code yyyy-MM-dd}。
 */
@Schema(description = "管理端评价列表筛选条件（全部可选，条件之间 AND）")
public class CommentQuery {

    @Schema(description = "状态：1 显示中 2 已隐藏", allowableValues = {"1", "2"}, example = "1")
    private Integer status;

    @Schema(description = "商品 SPU ID", example = "100")
    private Long spuId;

    @Schema(description = "关键词：评价内容 / 昵称 / 商品名，≤32 字", example = "灰枣")
    private String keyword;

    @Schema(description = "评分 1~5，不传为全部", allowableValues = {"1", "2", "3", "4", "5"}, example = "5")
    private Integer score;

    @Schema(description = "是否已回复：true 只看已回复，false 只看待回复，不传为全部", example = "false")
    private Boolean replied;

    @Schema(description = "是否只看有图评价", example = "true")
    private Boolean withImage;

    @Schema(description = "评价创建日期下界（含当天，yyyy-MM-dd）", example = "2026-12-01")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate from;

    @Schema(description = "评价创建日期上界（含当天，yyyy-MM-dd）", example = "2026-12-21")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate to;

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Long getSpuId() {
        return spuId;
    }

    public void setSpuId(Long spuId) {
        this.spuId = spuId;
    }

    public String getKeyword() {
        return keyword;
    }

    public void setKeyword(String keyword) {
        this.keyword = keyword;
    }

    public Integer getScore() {
        return score;
    }

    public void setScore(Integer score) {
        this.score = score;
    }

    public Boolean getReplied() {
        return replied;
    }

    public void setReplied(Boolean replied) {
        this.replied = replied;
    }

    public Boolean getWithImage() {
        return withImage;
    }

    public void setWithImage(Boolean withImage) {
        this.withImage = withImage;
    }

    public LocalDate getFrom() {
        return from;
    }

    public void setFrom(LocalDate from) {
        this.from = from;
    }

    public LocalDate getTo() {
        return to;
    }

    public void setTo(LocalDate to) {
        this.to = to;
    }
}
