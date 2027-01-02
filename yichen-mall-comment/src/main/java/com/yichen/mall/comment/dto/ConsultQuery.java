package com.yichen.mall.comment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 管理端商品咨询列表筛选条件（M94）。
 *
 * <p>全部字段可选，条件之间 AND；分页由 {@code pageNo/pageSize} 单独传。
 */
@Schema(description = "管理端商品咨询列表筛选条件（全部可选，条件之间 AND）")
public class ConsultQuery {

    @Schema(description = "状态：0 待回复 1 已回复 2 已关闭", allowableValues = {"0", "1", "2"}, example = "0")
    private Integer status;

    @Schema(description = "商品 SPU ID", example = "100")
    private Long spuId;

    @Schema(description = "关键词：问题 / 回复 / 商品名，≤32 字", example = "L 码")
    private String keyword;

    @Schema(description = "统计窗口天数：只认 1 / 7 / 30 / 90，缺省 7", allowableValues = {"1", "7", "30", "90"},
            example = "7")
    private Integer days;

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

    public Integer getDays() {
        return days;
    }

    public void setDays(Integer days) {
        this.days = days;
    }
}
