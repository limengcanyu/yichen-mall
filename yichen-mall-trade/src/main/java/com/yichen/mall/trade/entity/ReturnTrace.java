package com.yichen.mall.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 退货物流轨迹节点（对应表 oms_return_trace）。
 *
 * <p>与发货轨迹 {@link ShipTrace} 物理隔离：发货按包裹（{@code package_id}）组织、一单可多包裹，
 * 退货按售后单（{@code refund_id}）组织、一售后单只有一条退货物流。两者共用 {@code LogisticsChannel}
 * 渠道与「懒同步 + 唯一键幂等」的口径，但不共用表。
 */
@TableName("oms_return_trace")
public class ReturnTrace {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    /** oms_refund.id */
    private Long refundId;

    /** 冗余售后单号，便于排查 */
    private String refundNo;

    /** 节点时间 */
    private LocalDateTime nodeTime;

    /** PICKED / TRANSIT / DELIVERING / SIGNED / EXCEPTION */
    private String statusCode;

    /** 节点文案 */
    private String description;

    /** 节点地点 */
    private String location;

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

    public Long getRefundId() {
        return refundId;
    }

    public void setRefundId(Long refundId) {
        this.refundId = refundId;
    }

    public String getRefundNo() {
        return refundNo;
    }

    public void setRefundNo(String refundNo) {
        this.refundNo = refundNo;
    }

    public LocalDateTime getNodeTime() {
        return nodeTime;
    }

    public void setNodeTime(LocalDateTime nodeTime) {
        this.nodeTime = nodeTime;
    }

    public String getStatusCode() {
        return statusCode;
    }

    public void setStatusCode(String statusCode) {
        this.statusCode = statusCode;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getLocation() {
        return location;
    }

    public void setLocation(String location) {
        this.location = location;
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
