package com.yichen.mall.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 包裹物流轨迹节点：一行 = 一个时间点上的一个状态。
 *
 * <p>唯一键 {@code (package_id, node_time, status_code)}，同步一律 INSERT IGNORE，重复拉取不会膨胀。
 * 节点来自 {@code LogisticsChannel}（当前只有 Mock 渠道），落库是为了缓存与真实渠道计费节流。
 */
@TableName("oms_ship_trace")
public class ShipTrace {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    private Long packageId;

    private String packageNo;

    private LocalDateTime nodeTime;

    private String statusCode;

    private String description;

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

    public Long getPackageId() {
        return packageId;
    }

    public void setPackageId(Long packageId) {
        this.packageId = packageId;
    }

    public String getPackageNo() {
        return packageNo;
    }

    public void setPackageNo(String packageNo) {
        this.packageNo = packageNo;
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
