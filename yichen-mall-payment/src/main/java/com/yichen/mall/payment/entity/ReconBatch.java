package com.yichen.mall.payment.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 支付对账批次（对应表 oms_recon_batch，M54）。
 *
 * <p>汇总字段是对账那一刻的快照：差异被标记处理或忽略都不会改动这里的数，
 * 只有 status 会从「待处理」推到「已处理完」。
 */
@TableName("oms_recon_batch")
public class ReconBatch {

    /** 主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 对账单号：RC+yyyyMMdd+6 位序号 */
    private String reconNo;

    /** 支付渠道：mock/wechat/alipay */
    private String channel;

    /** 账期日（按 pay_time 归集） */
    private LocalDate reconDate;

    /** 账单来源：1 模拟生成 2 CSV 导入 */
    private Integer source;

    /** 库内成功支付单笔数（快照） */
    private Integer localCount;

    /** 库内成功支付金额之和（快照） */
    private BigDecimal localAmount;

    /** 渠道账单笔数（快照） */
    private Integer channelCount;

    /** 渠道账单金额之和（快照） */
    private BigDecimal channelAmount;

    /** 两边都有且金额一致的笔数 */
    private Integer matchedCount;

    /** 差异笔数 = 并集 - 一致 */
    private Integer diffCount;

    /** 差异金额绝对值之和 */
    private BigDecimal diffAmount;

    /** 0 待处理 1 已平账 2 已处理完 9 已作废 */
    private Integer status;

    /** 对账执行人 */
    private String operatedBy;

    /** 对账执行时间 */
    private LocalDateTime operatedAt;

    /** 作废人 */
    private String voidedBy;

    /** 作废时间 */
    private LocalDateTime voidedAt;

    /** 备注 */
    private String remark;

    /** 租户ID */
    private Long tenantId;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 更新时间 */
    private LocalDateTime updatedAt;

    /** 逻辑删除 */
    @TableLogic
    private Integer deleted;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getReconNo() {
        return reconNo;
    }

    public void setReconNo(String reconNo) {
        this.reconNo = reconNo;
    }

    public String getChannel() {
        return channel;
    }

    public void setChannel(String channel) {
        this.channel = channel;
    }

    public LocalDate getReconDate() {
        return reconDate;
    }

    public void setReconDate(LocalDate reconDate) {
        this.reconDate = reconDate;
    }

    public Integer getSource() {
        return source;
    }

    public void setSource(Integer source) {
        this.source = source;
    }

    public Integer getLocalCount() {
        return localCount;
    }

    public void setLocalCount(Integer localCount) {
        this.localCount = localCount;
    }

    public BigDecimal getLocalAmount() {
        return localAmount;
    }

    public void setLocalAmount(BigDecimal localAmount) {
        this.localAmount = localAmount;
    }

    public Integer getChannelCount() {
        return channelCount;
    }

    public void setChannelCount(Integer channelCount) {
        this.channelCount = channelCount;
    }

    public BigDecimal getChannelAmount() {
        return channelAmount;
    }

    public void setChannelAmount(BigDecimal channelAmount) {
        this.channelAmount = channelAmount;
    }

    public Integer getMatchedCount() {
        return matchedCount;
    }

    public void setMatchedCount(Integer matchedCount) {
        this.matchedCount = matchedCount;
    }

    public Integer getDiffCount() {
        return diffCount;
    }

    public void setDiffCount(Integer diffCount) {
        this.diffCount = diffCount;
    }

    public BigDecimal getDiffAmount() {
        return diffAmount;
    }

    public void setDiffAmount(BigDecimal diffAmount) {
        this.diffAmount = diffAmount;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public String getOperatedBy() {
        return operatedBy;
    }

    public void setOperatedBy(String operatedBy) {
        this.operatedBy = operatedBy;
    }

    public LocalDateTime getOperatedAt() {
        return operatedAt;
    }

    public void setOperatedAt(LocalDateTime operatedAt) {
        this.operatedAt = operatedAt;
    }

    public String getVoidedBy() {
        return voidedBy;
    }

    public void setVoidedBy(String voidedBy) {
        this.voidedBy = voidedBy;
    }

    public LocalDateTime getVoidedAt() {
        return voidedAt;
    }

    public void setVoidedAt(LocalDateTime voidedAt) {
        this.voidedAt = voidedAt;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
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
