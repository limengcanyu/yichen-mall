package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.product.service.StockLogService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端库存流水查询。
 */
@RestController
@RequestMapping("/api/admin/stock-logs")
public class StockLogController {

    private final StockLogService stockLogService;

    public StockLogController(StockLogService stockLogService) {
        this.stockLogService = stockLogService;
    }

    @GetMapping
    public R<PageResult<Map<String, Object>>> page(
            @RequestParam(required = false) Long skuId,
            @RequestParam(required = false) String orderNo,
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "20") long pageSize) {
        return R.ok(stockLogService.page(skuId, orderNo, pageNo, pageSize));
    }
}
