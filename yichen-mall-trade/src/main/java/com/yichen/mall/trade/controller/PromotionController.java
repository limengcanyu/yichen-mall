package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.trade.service.PromotionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 买家侧满减活动（M30）：公开可看，用于首页/详情角标与结算页提示。
 */
@RestController
@RequestMapping("/api/mall/promotions")
@Tag(name = "满减活动", description = "进行中的店铺满减活动（公开）")
public class PromotionController {

    private final PromotionService promotionService;

    public PromotionController(PromotionService promotionService) {
        this.promotionService = promotionService;
    }

    @Operation(summary = "进行中的满减活动",
            description = "公开接口：只返回启用且处在时间窗内的活动，含档位与「满 200 减 30」文案；"
                    + "已停用/未开始/已结束不出现")
    @GetMapping
    public R<List<Map<String, Object>>> mallList() {
        return R.ok(promotionService.mallList());
    }
}
