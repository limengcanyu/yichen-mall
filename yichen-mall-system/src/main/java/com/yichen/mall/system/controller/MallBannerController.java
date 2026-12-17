package com.yichen.mall.system.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.system.service.BannerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 买家端首页运营位（公开，游客可见）。
 */
@Tag(name = "首页运营位", description = "买家端首页轮播的公开读取，仅返回上架项，按 sort 升序")
@RestController
@RequestMapping("/api/mall/banners")
public class MallBannerController {

    private final BannerService bannerService;

    public MallBannerController(BannerService bannerService) {
        this.bannerService = bannerService;
    }

    @Operation(summary = "首页运营位列表",
            description = "无需登录。只返回 status=1 的项，按 sort、id 升序；每项含 title、subtitle、"
                    + "imageUrl（可空，空时前台用渐变底）、linkType（NONE/PRODUCT/CATEGORY）与 linkTarget")
    @GetMapping
    public R<List<Map<String, Object>>> list() {
        return R.ok(bannerService.listPublic());
    }
}
