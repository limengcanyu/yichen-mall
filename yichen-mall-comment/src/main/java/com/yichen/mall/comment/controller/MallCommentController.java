package com.yichen.mall.comment.controller;

import com.yichen.mall.comment.service.CommentService;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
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
@RestController
@RequestMapping("/api/mall/spus")
public class MallCommentController {

    private final CommentService commentService;

    public MallCommentController(CommentService commentService) {
        this.commentService = commentService;
    }

    /** 评价列表，withImage=true 时只看有图评价。 */
    @GetMapping("/{spuId}/comments")
    public R<PageResult<Map<String, Object>>> list(
            @PathVariable Long spuId,
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(defaultValue = "false") boolean withImage) {
        return R.ok(commentService.mallPage(spuId, pageNo, pageSize, withImage));
    }

    /** 评分汇总：均分、条数、星级分布、好评率、有图数。 */
    @GetMapping("/{spuId}/comment-summary")
    public R<Map<String, Object>> summary(@PathVariable Long spuId) {
        return R.ok(commentService.summary(spuId));
    }
}
