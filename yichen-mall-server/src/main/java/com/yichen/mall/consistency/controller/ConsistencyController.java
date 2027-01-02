package com.yichen.mall.consistency.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.consistency.dto.ConsistencyViews;
import com.yichen.mall.consistency.service.ConsistencyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理端数据一致性巡检（M92）：15 项跨表不变量的只读体检。
 *
 * <p>两个端点：清单（先渲染骨架）与跑一次（拿结果）。巡检**不改任何数据**，
 * 因此「发现问题」后必须由人按 {@code hint} 去对应页面处理——这里没有修复接口。
 */
@RestController
@RequestMapping("/api/admin/consistency")
@Tag(name = "管理端-一致性巡检",
        description = "15 项跨表不变量的只读体检：清单、跑一次（含前 5 条样本）（仅 ADMIN）")
public class ConsistencyController {

    private final ConsistencyService consistencyService;

    public ConsistencyController(ConsistencyService consistencyService) {
        this.consistencyService = consistencyService;
    }

    @GetMapping("/items")
    @Operation(summary = "检查项清单",
            description = "返回 15 项检查的编码、中文名、领域分组、级别、口径与处理指引，不含结果。"
                    + "顺序固定（售后与额度 → 库存 → 积分与券 → 单据状态），页面与文档同序。")
    public R<List<ConsistencyViews.ItemView>> items() {
        return R.ok(consistencyService.items());
    }

    @PostMapping("/run")
    @Operation(summary = "跑一次巡检",
            description = "省略 body 或 codes 为空即全跑 15 项；指定 codes 时只跑指定项（去重保序，"
                    + "未知编码整单拒绝「未知检查项：X」）。逐项独立执行：某项 SQL 失败只把该项标 error，"
                    + "不影响其余项。只读，不落库、不改数据。")
    public R<ConsistencyViews.Report> run(
            @Parameter(description = "指定检查项编码；省略即全跑")
            @RequestBody(required = false) ConsistencyViews.RunRequest request) {
        return R.ok(consistencyService.run(request == null ? null : request.codes()));
    }
}
