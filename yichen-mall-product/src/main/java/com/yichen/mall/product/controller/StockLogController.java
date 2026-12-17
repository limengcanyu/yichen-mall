package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.product.service.StockLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端库存流水查询。
 */
@Tag(name = "库存流水", description = "按 SKU / 订单号追溯库存变动（锁定、支付扣减、取消回补、盘点调整）")
@RestController
@RequestMapping("/api/admin/stock-logs")
public class StockLogController {

    private final StockLogService stockLogService;

    public StockLogController(StockLogService stockLogService) {
        this.stockLogService = stockLogService;
    }

    @Operation(summary = "库存流水分页",
            description = "按 id 倒序；skuId、orderNo、changeType 可单独或组合筛选。每项含变更类型、"
                    + "变更量、变更后余量快照（stockAfter/lockedStockAfter）、订单号与操作人")
    @GetMapping
    public R<PageResult<Map<String, Object>>> page(
            @Parameter(description = "SKU ID，精确匹配") @RequestParam(required = false) Long skuId,
            @Parameter(description = "订单号，精确匹配") @RequestParam(required = false) String orderNo,
            @Parameter(description = "变更类型：1 锁定 / 2 支付扣减 / 3 取消回补 / 4 盘点调整")
            @RequestParam(required = false) Integer changeType,
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "20") long pageSize) {
        return R.ok(stockLogService.page(skuId, orderNo, changeType, pageNo, pageSize));
    }
}
