package com.yichen.mall.comment.controller;

import com.yichen.mall.comment.dto.ConsultQuery;
import com.yichen.mall.comment.dto.ConsultReplyRequest;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端商品咨询（M94，仅 ADMIN，权限点沿用评价模块的 {@code comment:view / comment:moderate}）。
 */
@Tag(name = "管理端商品咨询", description = "咨询台账：区间汇总、分页列表、回复与关闭；权限点与评价模块共用")
@RestController
@RequestMapping("/api/admin/consults")
public class AdminConsultController {

    private final ConsultService consultService;

    public AdminConsultController(ConsultService consultService) {
        this.consultService = consultService;
    }

    /** 区间汇总：分母是窗口内全部咨询，平均回复时长按已回复行现算。 */
    @Operation(summary = "咨询区间汇总",
            description = "`days` 只认 1 / 7 / 30 / 90（缺省 30，非法回落默认）。`replyRate` = 已回复 / 总数 × 100，"
                    + "固定一位小数，分母含待回复与已关闭；`avgReplyHours` 是已回复行的平均回复时长（一位小数），"
                    + "没有已回复的返回 null（页面显示 `—`，不是 0.0）")
    @GetMapping("/summary")
    public R<ConsultViews.Summary> summary(
            @Parameter(description = "统计窗口天数：1 / 7 / 30 / 90，缺省 30", example = "30")
            @RequestParam(required = false) Integer days) {
        return R.ok(consultService.summary(days));
    }

    /** 台账列表：状态 / 商品 / 关键词 / 窗口天数，条件之间 AND。 */
    @Operation(summary = "咨询分页列表",
            description = "可选筛选：status(0 待回复 / 1 已回复 / 2 已关闭)、spuId、"
                    + "keyword(问题 / 回复 / 商品名，≤32 字)、days(1 / 7 / 30 / 90，缺省 7)；"
                    + "条件之间 AND，排序固定提问时间倒序、同秒按 id 兜底")
    @GetMapping
    public R<PageResult<ConsultViews.AdminItem>> page(
            @Parameter(description = "页码，从 1 开始", example = "1")
            @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，默认 10", example = "10")
            @RequestParam(defaultValue = "10") long pageSize,
            @Parameter(hidden = true) ConsultQuery query) {
        return R.ok(consultService.adminPage(query, pageNo, pageSize));
    }

    /** 回复：只接受待回复，回复后不可修改；首次回复会发一条站内通知给提问会员。 */
    @Operation(summary = "回复咨询",
            description = "只接受 `status=0`（待回复）；回复内容 1~1000 字，内容 / 时间 / 回复人一次写入，**回复后不可修改**。"
                    + "已是待回复以外的状态：已回复幂等返回当前单（不重复发通知）、已关闭报「已关闭的咨询不能再回复」。"
                    + "首次回复成功后给提问会员发一条站内通知（分类 3 会员，bizType=consult），发信失败只记日志不影响回复")
    @PostMapping("/{id}/reply")
    public R<ConsultViews.AdminItem> reply(@PathVariable Long id,
                                           @Valid @RequestBody ConsultReplyRequest request) {
        return R.ok(consultService.reply(id, request.getContent(), operatorName()));
    }

    /** 关闭：待回复与已回复都能关，已关闭再关幂等返回当前单。 */
    @Operation(summary = "关闭咨询",
            description = "待回复与已回复都可关闭，写入关闭时间；已关闭再关幂等返回当前单。"
                    + "关闭后不能再回复，也不会再出现在公开的「问大家」里")
    @PostMapping("/{id}/close")
    public R<ConsultViews.AdminItem> close(@PathVariable Long id) {
        return R.ok(consultService.close(id));
    }

    /** 回复人快照取当前管理员用户名，取不到兜「管理员」。 */
    private String operatorName() {
        LoginContext.LoginUser user = LoginContext.get();
        if (user == null || user.username() == null || user.username().isBlank()) {
            return "管理员";
        }
        return user.username();
    }
}
