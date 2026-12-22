package com.yichen.mall.comment.controller;

import com.yichen.mall.comment.dto.CommentQuery;
import com.yichen.mall.comment.dto.CommentReplyRequest;
import com.yichen.mall.comment.dto.CommentShopSummary;
import com.yichen.mall.comment.dto.CommentStatusRequest;
import com.yichen.mall.comment.service.CommentService;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "管理端评价", description = "评价运营：店铺级汇总、筛选列表、隐藏 / 显示与商家回复")
@RestController
@RequestMapping("/api/admin/comments")
public class AdminCommentController {

    private final CommentService commentService;

    public AdminCommentController(CommentService commentService) {
        this.commentService = commentService;
    }

    /** 店铺级评价汇总：均分、好评率、星级分布、待回复等。 */
    @Operation(summary = "店铺级评价汇总",
            description = "均分 / 好评率 / 星级分布 / 待回复只统计显示中评价；总数 / 有图 / 近 7 天新增含已隐藏。"
                    + "全部现算聚合，不随列表筛选变化，金额与比率按 1 位小数、HALF_UP 收敛。")
    @GetMapping("/summary")
    public R<CommentShopSummary> summary() {
        return R.ok(commentService.summaryOfShop());
    }

    /**
     * 评价列表：状态 / 商品 / 关键词 / 评分 / 回复状态 / 有图 / 创建日期区间，条件之间 AND。
     */
    @Operation(summary = "评价分页列表",
            description = "可选筛选：status(1 显示中 / 2 已隐藏)、spuId、keyword(评价内容 / 昵称 / 商品名)、"
                    + "score(1~5)、replied(true 只看已回复 / false 只看待回复)、withImage、"
                    + "from/to(创建日期 yyyy-MM-dd，含两端)。待回复判定为 reply 为空（NULL 或空串），"
                    + "from 晚于 to 报业务错误；排序固定 id 倒序。")
    @GetMapping
    public R<PageResult<Map<String, Object>>> page(
            @Parameter(description = "页码，从 1 开始", example = "1")
            @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，默认 10", example = "10")
            @RequestParam(defaultValue = "10") long pageSize,
            @Parameter(hidden = true) CommentQuery query) {
        return R.ok(commentService.adminPage(pageNo, pageSize, query));
    }

    /** 显示 / 隐藏评价，商品评分同步重算。 */
    @Operation(summary = "显示/隐藏评价",
            description = "仅 ADMIN。status 1 显示 / 0 隐藏；隐藏后买家端不再展示，SPU 均分与评价数随之重算。"
                    + "隐藏不回收已发放的评价积分")
    @PutMapping("/{id}/status")
    public R<Void> changeStatus(@PathVariable Long id, @Valid @RequestBody CommentStatusRequest request) {
        commentService.changeStatus(id, request.getStatus());
        return R.ok();
    }

    /** 商家回复。 */
    @Operation(summary = "回复评价",
            description = "仅 ADMIN。一个评价一条商家回复，重复提交即覆盖；回复后该评价不再计入工作台的待回复待办")
    @PutMapping("/{id}/reply")
    public R<Void> reply(@PathVariable Long id, @Valid @RequestBody CommentReplyRequest request) {
        commentService.reply(id, request.getReply());
        return R.ok();
    }
}
