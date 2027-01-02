package com.yichen.mall.comment.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 商品咨询（M94）：一个咨询 = 一行，一问一答。
 *
 * <p>不变量：
 * <ul>
 *   <li>同一会员对同一商品**同时只能有一条待回复**（status=0），靠查询判，不建唯一键——
 *       回复之后再问是正常需求，唯一键会把第二次提问挡在「已存在」上；</li>
 *   <li>{@code spuName} / {@code memberName} 是提问时的快照，商品改名、会员改昵称都不回刷；</li>
 *   <li>回复不可修改：回复内容、时间、回复人同一条条件 UPDATE 写入，改口会让已发通知与页面不一致。</li>
 * </ul>
 */
@TableName("pms_consult")
public class Consult {

    /** 状态：待回复。 */
    public static final int STATUS_PENDING = 0;

    /** 状态：已回复。 */
    public static final int STATUS_REPLIED = 1;

    /** 状态：已关闭。 */
    public static final int STATUS_CLOSED = 2;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    private Long spuId;

    /** 问的是哪个规格，空即问整个商品 */
    private Long skuId;

    /** 商品名快照 */
    private String spuName;

    private Long memberId;

    /** 昵称快照（会员无昵称时为脱敏手机号） */
    private String memberName;

    private String question;

    /** 0 待回复 / 1 已回复 / 2 已关闭 */
    private Integer status;

    private String replyContent;

    private LocalDateTime repliedAt;

    /** 回复人用户名快照 */
    private String repliedBy;

    private LocalDateTime closedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @TableLogic
    private Integer deleted;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getSpuId() {
        return spuId;
    }

    public void setSpuId(Long spuId) {
        this.spuId = spuId;
    }

    public Long getSkuId() {
        return skuId;
    }

    public void setSkuId(Long skuId) {
        this.skuId = skuId;
    }

    public String getSpuName() {
        return spuName;
    }

    public void setSpuName(String spuName) {
        this.spuName = spuName;
    }

    public Long getMemberId() {
        return memberId;
    }

    public void setMemberId(Long memberId) {
        this.memberId = memberId;
    }

    public String getMemberName() {
        return memberName;
    }

    public void setMemberName(String memberName) {
        this.memberName = memberName;
    }

    public String getQuestion() {
        return question;
    }

    public void setQuestion(String question) {
        this.question = question;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public String getReplyContent() {
        return replyContent;
    }

    public void setReplyContent(String replyContent) {
        this.replyContent = replyContent;
    }

    public LocalDateTime getRepliedAt() {
        return repliedAt;
    }

    public void setRepliedAt(LocalDateTime repliedAt) {
        this.repliedAt = repliedAt;
    }

    public String getRepliedBy() {
        return repliedBy;
    }

    public void setRepliedBy(String repliedBy) {
        this.repliedBy = repliedBy;
    }

    public LocalDateTime getClosedAt() {
        return closedAt;
    }

    public void setClosedAt(LocalDateTime closedAt) {
        this.closedAt = closedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }
}
