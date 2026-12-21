package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.trade.service.RefundReasonService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 买家侧售后原因字典（M28）：公开接口，游客也能取。
 */
@RestController
@RequestMapping("/api/mall/refund-reasons")
@Tag(name = "售后原因", description = "买家申请售后时可选的原因（公开，只返回启用且适用于该类型的项）")
public class RefundReasonController {

    private final RefundReasonService refundReasonService;

    public RefundReasonController(RefundReasonService refundReasonService) {
        this.refundReasonService = refundReasonService;
    }

    @GetMapping
    @Operation(summary = "可选售后原因",
            description = "只返回启用项，按 sort_no 升序；type 取 1 仅退款 / 2 退货退款 / 3 换货，"
                    + "缺省或非法按 1 处理，不报错。")
    public R<List<Map<String, Object>>> list(
            @Parameter(description = "售后类型：1 仅退款 2 退货退款 3 换货", example = "1")
            @RequestParam(required = false) Integer type) {
        return R.ok(refundReasonService.mallList(type));
    }
}
