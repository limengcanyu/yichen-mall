package com.yichen.mall.framework.notice.dto;

import com.yichen.mall.framework.notice.NoticeTypes;
import com.yichen.mall.framework.notice.entity.Notice;

import java.time.LocalDateTime;

/**
 * 站内通知的返回结构（M93）。
 *
 * <p>全部 record + 包装类型：只读视图不做 DTO 校验，空值语义交给页面
 * （未读的 {@code readAt} 就是 null，不在后端编一个假时间）。
 */
public final class NoticeViews {

    private NoticeViews() {
    }

    /**
     * 买家侧一行消息。
     *
     * @param read 是否已读（{@code readAt != null}），页面直接用它决定圆点与灰化
     */
    public record Item(Long id, int category, String type, String typeName, String title, String content,
                       String bizType, Long bizId, String bizNo, boolean read, LocalDateTime readAt,
                       LocalDateTime createdAt) {

        public static Item of(Notice row) {
            return new Item(row.getId(), row.getCategory() == null ? 0 : row.getCategory(),
                    row.getType(), NoticeTypes.nameOf(row.getType()), row.getTitle(), row.getContent(),
                    row.getBizType(), row.getBizId(), row.getBizNo(), row.getReadAt() != null,
                    row.getReadAt(), row.getCreatedAt());
        }
    }

    /** 未读数：分类各一个 + 合计（四个数一次查完，不做四次接口）。 */
    public record UnreadCounts(long total, long trade, long aftersale, long member) {
    }

    /**
     * 管理端台账查询条件。
     *
     * @param type   事件码，未登记或空视为不筛选
     * @param read   1 已读 / 0 未读，其它值视为不筛选
     * @param days   统计窗口，只认 1 / 7 / 30 / 90，非法回落 7
     */
    public record Query(Long memberId, String memberKeyword, String type, String bizNo, Integer read,
                        int days, long pageNo, long pageSize) {
    }

    /** 管理端台账一行：多带收件会员（手机号 / 昵称），客服核对「发给谁」用。 */
    public record AdminItem(Long id, Long memberId, String memberName, String memberPhone, int category,
                            String type, String typeName, String title, String content, String bizType,
                            String bizNo, boolean read, LocalDateTime readAt, LocalDateTime createdAt) {
    }

    /** 管理端概览：窗口内总数 / 未读 / 已读率 / 收件人数。 */
    public record AdminSummary(int days, long total, long unread, String readRate, long members) {
    }
}
