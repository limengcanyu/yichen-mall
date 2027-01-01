package com.yichen.mall.framework.idempotency.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 写接口幂等键（M90）：一行 = 一次带 {@code Idempotency-Key} 的写请求。
 *
 * <p>本表**不做逻辑删除**（因此没有 {@code @TableLogic}）：过期行由「同键重新占用」时物理 {@code DELETE}，
 * 唯一键 {@code (tenant_id, key_hash)} 是并发正确性的唯一保障。
 */
@TableName("sys_idempotency")
public class IdempotencyRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    /** SHA-256(tenant | userId | 归一化路径 | 客户端键)。 */
    private String keyHash;

    /** 客户端原始键（排障与证据保留）。 */
    private String idemKey;

    private Long userId;

    /** ADMIN / MEMBER / GUEST 快照。 */
    private String role;

    private String method;

    /** 归一化路径（数字段换成 *）。 */
    private String path;

    /** SHA-256(方法 | 完整路径 | 请求体)，识别键复用。 */
    private String requestHash;

    /** 0 进行中 / 1 已完成。 */
    private Integer status;

    /** 首次响应的 HTTP 状态（回放用）。 */
    private Integer httpStatus;

    /** 首次响应体；超过上限则置空并标 {@code truncated}。 */
    private String responseBody;

    /** 1 响应过大未缓存。 */
    private Integer truncated;

    private LocalDateTime expireAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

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

    public String getKeyHash() {
        return keyHash;
    }

    public void setKeyHash(String keyHash) {
        this.keyHash = keyHash;
    }

    public String getIdemKey() {
        return idemKey;
    }

    public void setIdemKey(String idemKey) {
        this.idemKey = idemKey;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getMethod() {
        return method;
    }

    public void setMethod(String method) {
        this.method = method;
    }

    public String getPath() {
        return path;
    }

    public void setPath(String path) {
        this.path = path;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public void setRequestHash(String requestHash) {
        this.requestHash = requestHash;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Integer getHttpStatus() {
        return httpStatus;
    }

    public void setHttpStatus(Integer httpStatus) {
        this.httpStatus = httpStatus;
    }

    public String getResponseBody() {
        return responseBody;
    }

    public void setResponseBody(String responseBody) {
        this.responseBody = responseBody;
    }

    public Integer getTruncated() {
        return truncated;
    }

    public void setTruncated(Integer truncated) {
        this.truncated = truncated;
    }

    public LocalDateTime getExpireAt() {
        return expireAt;
    }

    public void setExpireAt(LocalDateTime expireAt) {
        this.expireAt = expireAt;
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
