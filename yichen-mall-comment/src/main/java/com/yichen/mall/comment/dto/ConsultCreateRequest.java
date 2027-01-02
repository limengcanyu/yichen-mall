package com.yichen.mall.comment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 买家提交商品咨询（M94）。
 *
 * <p>长度只在这里拦上限（500），下限 5 字与「纯空白」由服务层判：
 * {@code @NotBlank} 只保证不是空串，解不出「太短」的业务文案。
 */
@Schema(description = "买家提交商品咨询")
public class ConsultCreateRequest {

    @Schema(description = "商品 SPU ID", example = "100", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "请选择要咨询的商品")
    private Long spuId;

    @Schema(description = "规格 SKU ID，不传即问整个商品", example = "200")
    private Long skuId;

    @Schema(description = "问题正文：5~500 字", example = "175cm / 65kg 穿 L 码会不会短？",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "咨询内容不能为空")
    @Size(max = 500, message = "咨询最多 500 字")
    private String content;

    public Long getSpuId() {
        return spuId;
    }

    public void setSpuId(Long spuId) {
        this.spuId = spuId;
    }

    public Long getSkuId() {
        return skuId;
    }

    public void setSkuId(Long skuId) {
        this.skuId = skuId;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }
}
