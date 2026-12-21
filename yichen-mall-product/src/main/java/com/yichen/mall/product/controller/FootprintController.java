package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.product.service.FootprintService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 买家前台 · 商品浏览足迹（M24）。仅登录会员可用；前端 fire-and-forget 上报，失败不打扰用户。
 */
@Tag(name = "买家足迹", description = "登录会员的商品浏览足迹：进详情页上报、列表、清空；每人保留最近 200 条")
@RestController
@RequestMapping("/api/footprints")
public class FootprintController {

    private final FootprintService footprintService;

    public FootprintController(FootprintService footprintService) {
        this.footprintService = footprintService;
    }

    @Operation(summary = "记录浏览",
            description = "同一商品只留一条，重复浏览刷新时间并累加 viewCount；已下架/已删除商品返回 "
                    + "recorded=false（不落库、不报错）。写完按每人 200 条上限裁剪")
    @PostMapping("/{spuId}")
    public R<Map<String, Object>> record(
            @Parameter(description = "商品 SPU ID", example = "100") @PathVariable Long spuId) {
        return R.ok(footprintService.record(requireMember(), spuId));
    }

    @Operation(summary = "我的足迹",
            description = "按最近浏览时间倒序；每项带 price（该商品最低 SKU 价）、viewedAt、viewCount、onSale")
    @GetMapping
    public R<PageResult<Map<String, Object>>> page(
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，默认 20，上限 100")
            @RequestParam(defaultValue = "20") long pageSize) {
        return R.ok(footprintService.page(requireMember(), pageNo, pageSize));
    }

    @Operation(summary = "清空足迹", description = "逻辑删除当前会员全部有效足迹，返回清掉的条数 cleared")
    @DeleteMapping
    public R<Map<String, Object>> clear() {
        return R.ok(footprintService.clear(requireMember()));
    }

    private Long requireMember() {
        Long userId = LoginContext.getUserId();
        if (userId == null || !"MEMBER".equals(LoginContext.getRole())) {
            throw new BizException("请先登录会员后再使用浏览足迹");
        }
        return userId;
    }
}
