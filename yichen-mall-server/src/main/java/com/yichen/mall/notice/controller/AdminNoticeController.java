package com.yichen.mall.notice.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.notice.dto.NoticeViews;
import com.yichen.mall.member.service.AdminNoticeQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端站内通知台账（M93）：只读，客服核对「这条消息发给谁、什么时候发、读没读」。
 *
 * <p>没有任何写入口——不发消息、不补发、不删除：发送只发生在业务状态流转处
 * （支付成功 / 首发发货 / 售后同意 / 退款到账 / 换货补发），管理端删一条消息等于篡改买家凭证。
 * 只本店可见（租户插件自动补 {@code tenant_id}），守 R1。
 */
@RestController
@RequestMapping("/api/admin/notices")
@Tag(name = "管理端-消息通知", description = "站内通知台账与概览（仅 ADMIN，只读、只本店可见）")
public class AdminNoticeController {

    private final AdminNoticeQueryService adminNoticeQueryService;

    public AdminNoticeController(AdminNoticeQueryService adminNoticeQueryService) {
        this.adminNoticeQueryService = adminNoticeQueryService;
    }

    @GetMapping
    @Operation(summary = "通知台账",
            description = "按发送时间倒序分页（同一秒按 id 兜底）。memberKeyword 同时模糊手机号与昵称（≤32 字，"
                    + "搜不到任何会员时返回空页而不是全量）；type 事件码未知视为不筛选；bizNo 精确匹配单号；"
                    + "read 1 已读 / 0 未读；days 只认 1 / 7 / 30 / 90，非法回落 7。")
    public R<PageResult<NoticeViews.AdminItem>> page(
            @Parameter(description = "会员 id（精确）", example = "12") @RequestParam(required = false)
            Long memberId,
            @Parameter(description = "会员关键字：手机号或昵称模糊，最多 32 字", example = "139")
            @RequestParam(required = false) String memberKeyword,
            @Parameter(description = "事件码：ORDER_PAID / ORDER_SHIPPED / REFUND_WAIT_RETURN / "
                    + "REFUND_DONE / EXCHANGE_RESHIPPED", example = "ORDER_SHIPPED")
            @RequestParam(required = false) String type,
            @Parameter(description = "单据号（精确），例如订单号或售后单号", example = "YC202701020001")
            @RequestParam(required = false) String bizNo,
            @Parameter(description = "读状态：1 已读 / 0 未读", example = "0") @RequestParam(required = false)
            Integer read,
            @Parameter(description = "统计区间（天），只认 1 / 7 / 30 / 90，非法回落 7", example = "7")
            @RequestParam(defaultValue = "7") int days,
            @Parameter(description = "页码，从 1 开始", example = "1") @RequestParam(defaultValue = "1")
            long pageNo,
            @Parameter(description = "每页条数，默认 20，最大 100", example = "20")
            @RequestParam(defaultValue = "20") long pageSize) {
        return R.ok(adminNoticeQueryService.page(new NoticeViews.Query(memberId, memberKeyword, type, bizNo,
                read, days, pageNo, pageSize)));
    }

    @GetMapping("/summary")
    @Operation(summary = "通知概览",
            description = "窗口内总数 / 未读数 / 已读率（一位小数百分比）/ 收件人数；窗口与台账同一套 days 归一")
    public R<NoticeViews.AdminSummary> summary(
            @Parameter(description = "统计区间（天），只认 1 / 7 / 30 / 90，非法回落 7", example = "7")
            @RequestParam(defaultValue = "7") int days) {
        return R.ok(adminNoticeQueryService.summary(days));
    }
}
