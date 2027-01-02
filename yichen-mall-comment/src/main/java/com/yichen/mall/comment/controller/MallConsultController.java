package com.yichen.mall.comment.controller;

import com.yichen.mall.comment.dto.ConsultViews;
import com.yichen.mall.comment.service.ConsultService;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 商品详情页「问大家」（M94）：免登录，只出已回复。
 */
@Tag(name = "商品咨询（公开）", description = "商品详情页的问大家：免登录，只返回商家已回复的咨询")
@RestController
@RequestMapping("/api/mall/spus")
public class MallConsultController {

    private final ConsultService consultService;

    public MallConsultController(ConsultService consultService) {
        this.consultService = consultService;
    }

    /** 某商品的已回复咨询：按回复时间倒序，不含会员与商品标识。 */
    @Operation(summary = "商品的已回复咨询",
            description = "免登录。只返回 `status=1`（已回复）的咨询，按回复时间倒序；"
                    + "只下发昵称快照、问题、回复与回复时间，不含 memberId / spuId / skuId；"
                    + "每页默认 5 条、上限 20 条")
    @GetMapping("/{spuId}/consults")
    public R<PageResult<ConsultViews.PublicItem>> page(
            @Parameter(description = "商品 SPU ID", example = "100")
            @PathVariable Long spuId,
            @Parameter(description = "页码，从 1 开始", example = "1")
            @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，默认 5、上限 20", example = "5")
            @RequestParam(defaultValue = "5") long pageSize) {
        return R.ok(consultService.publicPage(spuId, pageNo, pageSize));
    }
}
