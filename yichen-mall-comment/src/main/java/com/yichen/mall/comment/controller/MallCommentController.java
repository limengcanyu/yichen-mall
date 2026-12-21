package com.yichen.mall.comment.controller;

import com.yichen.mall.comment.service.CommentService;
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

import java.util.Map;

/**
 * 商品评价公开查询（买家前台，无需登录）。
 *
 * <p>路径挂在 {@code /api/mall/spus/**} 下，与商品浏览接口共用鉴权白名单。
 */
@Tag(name = "评价公开查询", description = "商品评价列表与评分汇总（免登录）")
@RestController
@RequestMapping("/api/mall/spus")
public class MallCommentController {

    private final CommentService commentService;

    public MallCommentController(CommentService commentService) {
        this.commentService = commentService;
    }

    /** 评价列表：可按全部 / 有图 / 好评 / 差评筛选。 */
    @Operation(summary = "商品评价列表",
            description = "只返回显示中评价，按 id 倒序。filter 支持 all / image(有图) / positive(>=4 星) / "
                    + "negative(<=2 星)，非法值回落 all 不报错；旧的 withImage=true 仍然生效且等价于 image。")
    @GetMapping("/{spuId}/comments")
    public R<PageResult<Map<String, Object>>> list(
            @Parameter(description = "商品 SPU ID", example = "100") @PathVariable Long spuId,
            @Parameter(description = "页码，从 1 开始", example = "1")
            @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，默认 10", example = "10")
            @RequestParam(defaultValue = "10") long pageSize,
            @Parameter(description = "旧参数：只看有图", example = "false")
            @RequestParam(defaultValue = "false") boolean withImage,
            @Parameter(description = "筛选：all / image / positive / negative", example = "positive")
            @RequestParam(required = false) String filter) {
        return R.ok(commentService.mallPage(spuId, pageNo, pageSize, withImage, filter));
    }

    /** 评分汇总：均分、条数、星级分布、好评率、有图数。 */
    @Operation(summary = "商品评分汇总", description = "均分、条数、星级分布、好评率（>=4 星占比）与有图数，只统计显示中评价。")
    @GetMapping("/{spuId}/comment-summary")
    public R<Map<String, Object>> summary(@PathVariable Long spuId) {
        return R.ok(commentService.summary(spuId));
    }
}
