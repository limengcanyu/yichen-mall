package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.trade.dto.FreightRuleRequest;
import com.yichen.mall.trade.service.FreightRuleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端运费规则（M29）：单店一条主数据，只有读取与保存。
 *
 * <p>不提供删除：停用即「全店免运费」，比删掉规则更可控，也不会让订单详情失去口径来源。
 */
@RestController
@RequestMapping("/api/admin/freight-rule")
@Tag(name = "管理端-运费规则", description = "满额包邮门槛与基础运费的读取和保存（仅 ADMIN）")
public class AdminFreightRuleController {

    private final FreightRuleService freightRuleService;

    public AdminFreightRuleController(FreightRuleService freightRuleService) {
        this.freightRuleService = freightRuleService;
    }

    @GetMapping
    @Operation(summary = "读取运费规则",
            description = "返回当前规则（含停用项）；没有配置过时返回 null，语义为全店免运费。"
                    + "previewText 为买家可见文案，permanentFree 表示门槛为 0 的永久包邮")
    public R<Map<String, Object>> detail() {
        return R.ok(freightRuleService.adminDetail());
    }

    @PutMapping
    @Operation(summary = "保存运费规则",
            description = "主数据式 upsert：没有记录就新建，有记录就覆盖。freeThreshold=0 表示永久包邮"
                    + "（此时 baseFee 自动归零）；enabled=0 后全店免运费。只影响之后的新订单，历史订单运费是下单快照")
    public R<Map<String, Object>> save(@Valid @RequestBody FreightRuleRequest request) {
        return R.ok(freightRuleService.adminSave(request));
    }
}
