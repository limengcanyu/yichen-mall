package com.yichen.mall.comment.controller;

import com.yichen.mall.comment.dto.CommentReplyRequest;
import com.yichen.mall.comment.dto.CommentStatusRequest;
import com.yichen.mall.comment.service.CommentService;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端评价管理（仅 ADMIN）。
 */
@RestController
@RequestMapping("/api/admin/comments")
public class AdminCommentController {

    private final CommentService commentService;

    public AdminCommentController(CommentService commentService) {
        this.commentService = commentService;
    }

    /** 评价列表：可按状态、商品与关键词筛选。 */
    @GetMapping
    public R<PageResult<Map<String, Object>>> page(
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) Long spuId,
            @RequestParam(required = false) String keyword) {
        return R.ok(commentService.adminPage(pageNo, pageSize, status, spuId, keyword));
    }

    /** 显示 / 隐藏评价，商品评分同步重算。 */
    @PutMapping("/{id}/status")
    public R<Void> changeStatus(@PathVariable Long id, @Valid @RequestBody CommentStatusRequest request) {
        commentService.changeStatus(id, request.getStatus());
        return R.ok();
    }

    /** 商家回复。 */
    @PutMapping("/{id}/reply")
    public R<Void> reply(@PathVariable Long id, @Valid @RequestBody CommentReplyRequest request) {
        commentService.reply(id, request.getReply());
        return R.ok();
    }
}
