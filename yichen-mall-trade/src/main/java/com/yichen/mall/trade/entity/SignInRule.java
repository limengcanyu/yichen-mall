package com.yichen.mall.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 会员签到规则（M34）。
 *
 * <p>单店只取一条生效规则：{@code enabled=1} 中 {@code sort_no, id} 最小的那条，
 * 与 {@code mkt_comment_reward_rule}、{@code mkt_freight_rule} 同款主数据式结构。
 * 一次签到发多少分 = {@code basePoints + (连续天数 % cycleDays == 0 ? cycleBonus : 0)}，
 * 发出去的数落在 {@code ums_member_sign_in} 的三个快照列里，改规则不回刷历史签到。
 */
@TableName("mkt_sign_in_rule")
public class SignInRule {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    /** 规则名称，仅后台可见 */
    private String name;

    /** 每日基础积分 */
    private Integer basePoints;

    /** 连签周期（天）：第 N 天、第 2N 天……发额外奖励 */
    private Integer cycleDays;

    /** 满一个周期的额外积分 */
    private Integer cycleBonus;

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

    public Integer getCycleDays() {
        return cycleDays;
    }

    public void setCycleDays(Integer cycleDays) {
        this.cycleDays = cycleDays;
    }

    public Integer getCycleBonus() {
        return cycleBonus;
    }

    public void setCycleBonus(Integer cycleBonus) {
        this.cycleBonus = cycleBonus;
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
