package com.yichen.mall.comment.controller;

import com.yichen.mall.comment.dto.CommentCreateRequest;
import com.yichen.mall.comment.dto.CommentCreateResult;
import com.yichen.mall.comment.service.CommentService;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 买家评价操作（需登录，会员与游客均可，按订单归属隔离）。
 */
@Tag(name = "商品评价（买家）", description = "买家提交评价与按订单查询，会员与游客均可，按订单归属隔离")
@RestController
@RequestMapping("/api/comments")
public class CommentController {

    private final CommentService commentService;

    public CommentController(CommentService commentService) {
        this.commentService = commentService;
    }

    /** 提交评价：仅已完成订单的明细，一条明细只能评一次；返回 {id, rewardPoints}（评价奖励 M33）。 */
    @Operation(summary = "提交评价",
            description = "需登录（会员或游客令牌）。按订单明细提交，一条明细只能评一次（重复报业务错误）；"
                    + "评分 1~5、最多 6 张图；会员按当前奖励规则发放积分并返回 `{id, rewardPoints}`，游客 rewardPoints 为 0；"
                    + "积分发放失败只记日志、不回滚已入库的评价")
    @PostMapping
    public R<CommentCreateResult> create(@Valid @RequestBody CommentCreateRequest request) {
        return R.ok(commentService.create(LoginContext.getUserId(), request));
    }

    /** 某订单各明细的评价状态，用于渲染「去评价 / 已评价」。 */
    @Operation(summary = "按订单查评价",
            description = "需登录。只返回当前账号在该订单下已提交的评价，越权按空列表处理")
    @GetMapping("/order/{orderId}")
    public R<List<Map<String, Object>>> byOrder(@PathVariable Long orderId) {
        return R.ok(commentService.listByOrder(LoginContext.getUserId(), orderId));
    }
}
