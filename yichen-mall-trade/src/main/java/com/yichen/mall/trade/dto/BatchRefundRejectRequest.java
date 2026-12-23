package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 批量拒绝售后的请求体。
 *
 * <p>拒绝理由对整批生效：批量拒绝是「同一批货同一个原因」的运营动作，
 * 逐单理由请走单笔 {@code POST /api/admin/refunds/{id}/reject}。
 */
@Schema(description = "批量拒绝售后")
public class BatchRefundRejectRequest {

    @Schema(description = "售后单 ID 列表，去重保序，最多 50 个",
            example = "[101, 102]", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotEmpty(message = "请选择要处理的售后单")
    @Size(max = 50, message = "一次最多处理 50 单")
    private List<Long> ids;

    @Schema(description = "拒绝理由，2~200 字，会展示给买家",
            example = "商品已签收超过售后期限，不符合退款条件",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请填写拒绝理由")
    @Size(min = 2, max = 200, message = "拒绝理由需 2~200 字")
    private String rejectReason;

    public List<Long> getIds() {
        return ids;
    }

    public void setIds(List<Long> ids) {
        this.ids = ids;
    }

    public String getRejectReason() {
        return rejectReason;
    }

    public void setRejectReason(String rejectReason) {
        this.rejectReason = rejectReason;
    }
}
