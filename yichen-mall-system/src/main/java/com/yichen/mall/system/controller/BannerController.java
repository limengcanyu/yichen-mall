package com.yichen.mall.system.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.system.dto.BannerSaveRequest;
import com.yichen.mall.system.service.BannerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 管理端首页运营位维护（仅 ADMIN）。
 */
@Tag(name = "首页运营位管理", description = "管理端维护首页轮播文案、配图、点击去向、排序与上下架")
@RestController
@RequestMapping("/api/admin/banners")
public class BannerController {

    private final BannerService bannerService;

    public BannerController(BannerService bannerService) {
        this.bannerService = bannerService;
    }

    @Operation(summary = "运营位列表（含下架）",
            description = "按 sort、id 升序，与买家端顺序一致；额外返回 status 与 updatedAt")
    @GetMapping
    public R<List<Map<String, Object>>> list() {
        return R.ok(bannerService.listAll());
    }

    @Operation(summary = "新增运营位",
            description = "标题必填；linkType=PRODUCT/CATEGORY 时 linkTarget 必填，NONE 时忽略。"
                    + "sort 默认 0，status 默认 1（上架）")
    @PostMapping
    public R<Long> create(@Valid @RequestBody BannerSaveRequest request) {
        return R.ok(bannerService.create(request));
    }

    @Operation(summary = "编辑运营位",
            description = "全量覆盖可变字段；id 不存在时报「运营位不存在」")
    @PutMapping("/{id}")
    public R<Void> update(@Parameter(description = "运营位 ID") @PathVariable Long id,
                          @Valid @RequestBody BannerSaveRequest request) {
        bannerService.update(id, request);
        return R.ok();
    }

    @Operation(summary = "删除运营位", description = "逻辑删除，买家端立即不可见")
    @DeleteMapping("/{id}")
    public R<Void> delete(@Parameter(description = "运营位 ID") @PathVariable Long id) {
        bannerService.delete(id);
        return R.ok();
    }
}
