package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 发货请求：登记承运商与运单号。
 *
 * <p>发货与状态流转同一条条件 UPDATE 落库，避免出现「已发货但没有物流信息」的订单；
 * 单号统一去空格并转大写，方便买家按单号查询与客服核对。
 */
@Schema(name = "ShipRequest", description = "管理端发货：填写承运商与运单号")
public class ShipRequest {

    @Schema(description = "承运商名称，1–32 字，允许自定义（前端给常用快递候选）", example = "顺丰速运",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请填写快递公司")
    @Size(max = 32, message = "快递公司名称过长")
    private String company;

    @Schema(description = "运单号，4–64 位，允许字母、数字与短横线；服务端去空格并转大写",
            example = "SF1234567890", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "请填写运单号")
    @Size(max = 64, message = "运单号过长")
    private String trackingNo;

    @Schema(description = "本次发货的明细与件数，可省略；省略表示剩余未发全部（一次性发完）",
            requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    @Valid
    @Size(max = 200, message = "单次发货明细过多")
    private List<ShipItemRequest> items;

    public String getCompany() {
        return company;
    }

    public void setCompany(String company) {
        this.company = company;
    }

    public String getTrackingNo() {
        return trackingNo;
    }

    public void setTrackingNo(String trackingNo) {
        this.trackingNo = trackingNo;
    }

    public List<ShipItemRequest> getItems() {
        return items;
    }

    public void setItems(List<ShipItemRequest> items) {
        this.items = items;
    }
}
