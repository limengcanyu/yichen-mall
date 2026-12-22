package com.yichen.mall.comment.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 评价奖励规则（M33）。
 *
 * <p>单店只取一条生效规则：{@code enabled=1} 中 {@code sort_no, id} 最小的那条，
 * 与 {@code mkt_freight_rule} 同款主数据式结构。奖励只由「规则 + 是否带图」决定，
 * 不看评分、不看金额；发出去的积分数落在 {@code pms_comment.reward_points} 快照里。
 */
@TableName("mkt_comment_reward_rule")
public class CommentRewardRule {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    /** 规则名称，仅后台可见 */
    private String name;

    /** 文字评价奖励（无图也发） */
    private Integer basePoints;

    /** 带图额外奖励（与 basePoints 相加） */
    private Integer imagePoints;

    /** 排序：多规则时取最小者生效 */
    private Integer sortNo;

    /** 1 启用 0 停用 */
    private Integer enabled;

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

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Integer getBasePoints() {
        return basePoints;
    }

    public void setBasePoints(Integer basePoints) {
        this.basePoints = basePoints;
    }

    public Integer getImagePoints() {
        return imagePoints;
    }

    public void setImagePoints(Integer imagePoints) {
        this.imagePoints = imagePoints;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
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
