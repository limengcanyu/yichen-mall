package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.product.service.FlashSaleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 买家侧限时折扣（M31）：公开可看，用于首页横条、详情促销价与倒计时。
 */
@RestController
@RequestMapping("/api/mall/flash-sales")
@Tag(name = "限时折扣", description = "进行中的单品限时折扣活动（公开）")
public class FlashSaleController {

    private final FlashSaleService flashSaleService;

    public FlashSaleController(FlashSaleService flashSaleService) {
        this.flashSaleService = flashSaleService;
    }

    @Operation(summary = "进行中的限时折扣活动",
            description = "公开接口：只返回启用且处在时间窗内的活动，含明细（skuId / 促销价 / 原价 / 商品名）；"
                    + "已停用、未开始、已结束不出现")
    @GetMapping
    public R<List<Map<String, Object>>> mallList() {
        return R.ok(flashSaleService.mallList());
    }
}
