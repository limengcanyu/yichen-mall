package com.yichen.mall.comment.controller;

import com.yichen.mall.comment.dto.ConsultCreateRequest;
import com.yichen.mall.comment.dto.ConsultViews;
import com.yichen.mall.comment.service.ConsultService;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 买家商品咨询（M94）：提问与「我的咨询」。仅会员可用，游客没有稳定的收件人。
 */
@Tag(name = "商品咨询（买家）", description = "买家在商品上提问与查看自己的咨询；仅会员可用，游客提问会被拒绝")
@RestController
@RequestMapping("/api/consults")
public class ConsultController {

    private final ConsultService consultService;

    public ConsultController(ConsultService consultService) {
        this.consultService = consultService;
    }

    /** 提问：校验上架与规格归属，同一商品同时只允许一条待回复。 */
    @Operation(summary = "提交商品咨询",
            description = "需会员登录。商品必须为上架状态，指定 skuId 时必须属于该 SPU 且在售；"
                    + "问题 5~500 字（trim 后）；同一会员对同一商品同时只能有一条待回复，"
                    + "再提问报「该商品还有待回复的咨询」。返回 `{id, consultNo, status, statusName}`")
    @PostMapping
    public R<ConsultViews.CreateResult> create(@Valid @RequestBody ConsultCreateRequest request) {
        return R.ok(consultService.create(LoginContext.getUserId(), request));
    }

    /** 我的咨询：只按本人查，带回复内容与时间。 */
    @Operation(summary = "我的咨询列表",
            description = "需会员登录。只返回本人提交的咨询，按提问时间倒序；"
                    + "`status` 可选（0 待回复 / 1 已回复 / 2 已关闭），不传为全部")
    @GetMapping("/mine")
    public R<PageResult<ConsultViews.MineItem>> mine(
            @Parameter(description = "状态：0 待回复 1 已回复 2 已关闭", example = "0")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "页码，从 1 开始", example = "1")
            @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，默认 10", example = "10")
            @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(consultService.mine(LoginContext.getUserId(), status, pageNo, pageSize));
    }
}
