package com.yichen.mall.comment.dto;

import com.yichen.mall.comment.entity.Consult;

/**
 * 商品咨询的下发视图（M94）：三套口径各自定型，避免用 {@code Map} 拼字段。
 *
 * <p>三套视图的边界是刻意的：
 * <ul>
 *   <li>{@link MineItem} 给买家自己看，带回复内容与时间；</li>
 *   <li>{@link PublicItem} 给商品详情页的「问大家」，**不含 memberId / spuId / skuId**——
 *       公开区不需要这些，也少一份可被爬的关联信息；</li>
 *   <li>{@link AdminItem} 给管理端台账，多带手机号后 4 位（同名昵称时客服要能区分人）。</li>
 * </ul>
 */
public final class ConsultViews {

    private ConsultViews() {
    }

    /** 状态中文名；未知码兜「待回复」以外的保守值，避免前端显示空白。 */
    public static String statusNameOf(Integer status) {
        if (status == null) {
            return "未知";
        }
        return switch (status) {
            case Consult.STATUS_PENDING -> "待回复";
            case Consult.STATUS_REPLIED -> "已回复";
            case Consult.STATUS_CLOSED -> "已关闭";
            default -> "未知";
        };
    }

    /** 咨询编号（由主键派生，不另存列）。管理端台账与通知正文共用。 */
    public static String noOf(Long id) {
        if (id == null || id <= 0) {
            return "-";
        }
        return String.format("C%06d", id);
    }

    /** 提问成功的返回。 */
    public record CreateResult(Long id, String consultNo, Integer status, String statusName) {
    }

    /** 买家「我的咨询」一行。 */
    public record MineItem(Long id,
                           String consultNo,
                           Long spuId,
                           String spuName,
                           String mainImage,
                           Long skuId,
                           String question,
                           Integer status,
                           String statusName,
                           String replyContent,
                           String repliedAt,
                           String createdAt) {
    }

    /** 公开「问大家」一行（只出已回复）。 */
    public record PublicItem(String memberName,
                             String question,
                             String replyContent,
                             String repliedAt) {
    }

    /** 管理端台账一行。{@code memberPhoneTail} 为手机号后 4 位（脱敏展示用，无手机号时为 null）。 */
    public record AdminItem(Long id,
                            String consultNo,
                            Long spuId,
                            String spuName,
                            Long skuId,
                            Long memberId,
                            String memberName,
                            String memberPhoneTail,
                            String question,
                            Integer status,
                            String statusName,
                            String replyContent,
                            String repliedAt,
                            String repliedBy,
                            String createdAt) {
    }

    /**
     * 管理端区间汇总。
     *
     * <p>{@code replyRate} 与 {@code avgReplyHours} 都是**字符串**：
     * 前者固定一位小数（{@code "0.0"}），后者没有已回复的为 {@code null}（页面显示 {@code —}），
     * 用 Double 会让「无数据」和「0.0 小时」在前端分不开。
     */
    public record Summary(int days,
                          long total,
                          long pending,
                          long replied,
                          long closed,
                          String replyRate,
                          String avgReplyHours) {
    }
}
