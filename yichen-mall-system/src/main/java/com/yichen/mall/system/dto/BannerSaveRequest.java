package com.yichen.mall.system.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 新增或编辑首页运营位。
 *
 * <p>跳转目标与类型联动：{@code linkType=PRODUCT|CATEGORY} 时 {@code linkTarget} 必填，
 * {@code NONE} 时忽略。
 */
@Schema(name = "BannerSaveRequest", description = "首页运营位新增/编辑请求体")
public class BannerSaveRequest {

    @Schema(description = "主标题", example = "易用的电商底座",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "主标题不能为空")
    @Size(max = 50, message = "主标题最多 50 字")
    private String title;

    @Schema(description = "副标题", example = "简易 · 变易 · 不易")
    @Size(max = 80, message = "副标题最多 80 字")
    private String subtitle;

    @Schema(description = "配图 URL，留空则前台用渐变底", example = "/uploads/banner/xxx.png")
    @Size(max = 255, message = "配图 URL 最多 255 字符")
    private String imageUrl;

    @Schema(description = "跳转类型：NONE 不跳 / PRODUCT 商品详情 / CATEGORY 分类列表",
            allowableValues = {"NONE", "PRODUCT", "CATEGORY"}, example = "PRODUCT")
    @Pattern(regexp = "NONE|PRODUCT|CATEGORY", message = "跳转类型只能是 NONE、PRODUCT 或 CATEGORY")
    private String linkType;

    @Schema(description = "跳转目标：商品 ID 或分类 ID；linkType=NONE 时忽略", example = "1000")
    private Long linkTarget;

    @Schema(description = "排序，小的排在前面", example = "1")
    private Integer sort;

    @Schema(description = "状态：1 上架 0 下架", allowableValues = {"0", "1"}, example = "1")
    private Integer status;

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getSubtitle() {
        return subtitle;
    }

    public void setSubtitle(String subtitle) {
        this.subtitle = subtitle;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public void setImageUrl(String imageUrl) {
        this.imageUrl = imageUrl;
    }

    public String getLinkType() {
        return linkType;
    }

    public void setLinkType(String linkType) {
        this.linkType = linkType;
    }

    public Long getLinkTarget() {
        return linkTarget;
    }

    public void setLinkTarget(Long linkTarget) {
        this.linkTarget = linkTarget;
    }

    public Integer getSort() {
        return sort;
    }

    public void setSort(Integer sort) {
        this.sort = sort;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }
}
