package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 批量处理售后的请求体（同意 / 确认收货）。
 *
 * <p>只传 id 列表，动作由接口路径决定；数量上限与去重在服务层再校验一次。
 */
@Schema(description = "批量处理售后（同意 / 确认收货）")
public class BatchRefundRequest {

    @Schema(description = "售后单 ID 列表，去重保序，最多 50 个",
            example = "[101, 102, 103]", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotEmpty(message = "请选择要处理的售后单")
    @Size(max = 50, message = "一次最多处理 50 单")
    private List<Long> ids;

    public List<Long> getIds() {
        return ids;
    }

    public void setIds(List<Long> ids) {
        this.ids = ids;
    }
}
