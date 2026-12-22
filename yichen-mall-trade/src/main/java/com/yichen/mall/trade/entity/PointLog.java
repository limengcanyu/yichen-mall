package com.yichen.mall.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 积分流水（M32）：{@code type} 1 消费获得 / 2 下单抵扣 / 3 退款退回 / 4 退款扣回 / 5 评价奖励（M33）/
 * 6 签到奖励（M34）。
 *
 * <p>评价奖励单独成类，是因为它不参与消费所得的增长值口径，也不随整单退款扣回。
 *
 * <p>{@code points} 带符号，{@code balanceAfter} 是变动后余额，两者都由服务层写入，
 * 前端只展示不再二次计算。
 */
@TableName("ums_point_log")
public class PointLog {

    public static final int TYPE_EARN = 1;
    public static final int TYPE_USE = 2;
    public static final int TYPE_RETURN = 3;
    public static final int TYPE_CLAWBACK = 4;
    /** 评价奖励（M33）：只加余额，不加成长值 */
    public static final int TYPE_COMMENT = 5;

    /** 签到奖励（M34）：只加余额，不加成长值 */
    public static final int TYPE_SIGN_IN = 6;
    /** 积分兑换优惠券（M35）：扣可用积分换券，points 为负数 */
    public static final int TYPE_EXCHANGE = 7;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    private Long memberId;

    /** 积分变动类型：1 消费获得 2 下单抵扣 3 退款退回 4 退款扣回 5 评价奖励 6 签到奖励 */
    private Integer type;

    /** 变动积分（带符号） */
    private Long points;

    /** 变动后余额 */
    private Long balanceAfter;

    private String orderNo;

    private String remark;

    private LocalDateTime createdAt;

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

    public Long getMemberId() {
        return memberId;
    }

    public void setMemberId(Long memberId) {
        this.memberId = memberId;
    }

    public Integer getType() {
        return type;
    }

    public void setType(Integer type) {
        this.type = type;
    }

    public Long getPoints() {
        return points;
    }

    public void setPoints(Long points) {
        this.points = points;
    }

    public Long getBalanceAfter() {
        return balanceAfter;
    }

    public void setBalanceAfter(Long balanceAfter) {
        this.balanceAfter = balanceAfter;
    }

    public String getOrderNo() {
        return orderNo;
    }

    public void setOrderNo(String orderNo) {
        this.orderNo = orderNo;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }
}
