package com.yichen.mall.product.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.product.service.FavoriteService;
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
 * 买家前台 · 商品收藏（M24）。仅登录会员可用，游客点击收藏由前端引导登录。
 */
@Tag(name = "买家收藏", description = "登录会员的商品收藏：加/取消/列表/状态，收藏幂等")
@RestController
@RequestMapping("/api/favorites")
public class FavoriteController {

    private final FavoriteService favoriteService;

    public FavoriteController(FavoriteService favoriteService) {
        this.favoriteService = favoriteService;
    }

    @Operation(summary = "加入收藏",
            description = "幂等：重复收藏不报错。返回 favorited=true 与该会员当前收藏总数 favoriteCount；"
                    + "商品不存在时返回业务错误")
    @PostMapping("/{spuId}")
    public R<Map<String, Object>> add(
            @Parameter(description = "商品 SPU ID", example = "100") @PathVariable Long spuId) {
        return R.ok(favoriteService.add(requireMember(), spuId));
    }

    @Operation(summary = "取消收藏", description = "逻辑删除有效收藏行；本来没收藏也返回成功，favorited=false")
    @DeleteMapping("/{spuId}")
    public R<Map<String, Object>> cancel(
            @Parameter(description = "商品 SPU ID", example = "100") @PathVariable Long spuId) {
        return R.ok(favoriteService.cancel(requireMember(), spuId));
    }

    @Operation(summary = "收藏状态", description = "商品详情页进页时查询按钮是否点亮，同时返回收藏总数")
    @GetMapping("/status")
    public R<Map<String, Object>> status(
            @Parameter(description = "商品 SPU ID", example = "100") @RequestParam Long spuId) {
        return R.ok(favoriteService.status(requireMember(), spuId));
    }

    @Operation(summary = "我的收藏",
            description = "按收藏时间倒序；每项带 price（该商品最低 SKU 价）、status、onSale。"
                    + "商品下架或已删除仍保留在列表里，onSale=false 由前端置灰")
    @GetMapping
    public R<PageResult<Map<String, Object>>> page(
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，默认 20，上限 100")
            @RequestParam(defaultValue = "20") long pageSize) {
        return R.ok(favoriteService.page(requireMember(), pageNo, pageSize));
    }

    private Long requireMember() {
        Long userId = LoginContext.getUserId();
        if (userId == null || !"MEMBER".equals(LoginContext.getRole())) {
            throw new BizException("请先登录会员后再收藏");
        }
        return userId;
    }
}
