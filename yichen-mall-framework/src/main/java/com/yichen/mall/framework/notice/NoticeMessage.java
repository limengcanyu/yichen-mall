package com.yichen.mall.framework.notice;

/**
 * 一条待发送的站内通知（M93）：模板产出的纯数据，不含任何持久化字段。
 *
 * <p>{@code memberId} 为 {@code null} 表示没有稳定收件人（游客下单、系统动作），
 * {@link com.yichen.mall.framework.notice.service.NoticeService#publish} 会直接丢弃，
 * 业务侧因此不需要在每个触发点各写一遍「是不是会员」的判断。
 *
 * @param memberId 收件会员（{@code ums_member.id}），null 即不发
 * @param category 分类，见 {@link NoticeTypes}
 * @param type     事件码，见 {@link NoticeTypes#ALL}
 * @param title    标题（≤64，模板已截断）
 * @param content  正文（≤255，模板已截断）
 * @param bizType  关联单据类型：order / refund
 * @param bizId    关联单据 id
 * @param bizNo    单号快照
 */
public record NoticeMessage(Long memberId,
                            int category,
                            String type,
                            String title,
                            String content,
                            String bizType,
                            Long bizId,
                            String bizNo) {

    /**
     * 登录用户 id → 会员 id。
     *
     * <p>买家游客的 userId 是服务端签发的**稳定负数**（{@code MallGuestController.guestUserId}），
     * 注册会员始终是正数；所以这里只按正负判定，不去查会员表——发信是旁路，多一次查询就多一次失败点。
     */
    public static Long memberIdOf(Long userId) {
        return userId == null || userId <= 0 ? null : userId;
    }
}
