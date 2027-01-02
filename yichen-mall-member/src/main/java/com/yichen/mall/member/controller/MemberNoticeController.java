package com.yichen.mall.member.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.notice.dto.NoticeViews;
import com.yichen.mall.framework.notice.service.NoticeService;
import com.yichen.mall.framework.security.LoginContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 买家前台 · 我的消息（M93，需会员令牌）。
 *
 * <p>会员模块只做「读当前登录会员 id」的薄壳，分页与计数全部在 {@link NoticeService}：
 * 通知是交易/售后的旁路产物，读写口径只有一份。
 *
 * <p>四个端点都按 {@code LoginContext.getUserId()} 收口，**不接受收件人参数**——
 * 否则改一个 id 就能看别人的消息。
 */
@RestController
@RequestMapping("/api/member/notices")
@Tag(name = "我的消息", description = "站内通知列表、未读数、标记已读（仅 MEMBER）")
public class MemberNoticeController {

    private final NoticeService noticeService;

    public MemberNoticeController(NoticeService noticeService) {
        this.noticeService = noticeService;
    }

    @Operation(summary = "我的消息分页",
            description = "按创建时间倒序（同一秒按 id 兜底）。category 1 交易 / 2 售后 / 3 会员，"
                    + "留空或非法值返回全部；unreadOnly=true 只看未读；size 上限 100、默认 20")
    @GetMapping
    public R<PageResult<NoticeViews.Item>> page(
            @Parameter(description = "分类：1 交易 2 售后 3 会员") @RequestParam(required = false)
            Integer category,
            @Parameter(description = "只看未读") @RequestParam(required = false) Boolean unreadOnly,
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") long page,
            @Parameter(description = "每页条数，默认 20，最大 100") @RequestParam(defaultValue = "20")
            long size) {
        return R.ok(noticeService.pageForMember(LoginContext.getUserId(), category, unreadOnly, page, size));
    }

    @Operation(summary = "未读数",
            description = "返回合计与三类未读（trade / aftersale / member）；买家「我的」页角标只用 total")
    @GetMapping("/unread-count")
    public R<NoticeViews.UnreadCounts> unreadCount() {
        return R.ok(noticeService.unreadCounts(LoginContext.getUserId()));
    }

    @Operation(summary = "标记一条已读",
            description = "幂等：已读再点也返回成功；消息不存在或不属于当前会员时按「消息不存在」拒绝")
    @PostMapping("/{id}/read")
    public R<Void> read(@Parameter(description = "消息 id") @PathVariable Long id) {
        if (!noticeService.markRead(LoginContext.getUserId(), id)) {
            throw new BizException("消息不存在");
        }
        return R.ok(null);
    }

    @Operation(summary = "全部标为已读", description = "只处理当前会员的未读消息，返回本次实际更新条数")
    @PostMapping("/read-all")
    public R<Long> readAll() {
        return R.ok(noticeService.markAllRead(LoginContext.getUserId()));
    }
}
