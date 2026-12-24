package com.yichen.mall.product.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 商品图片（相册与详情图，M49）。
 *
 * <p>{@code type} 只有两种：1 相册（详情页顶部轮播）、2 详情图（价格区下方长图竖排）。
 * 同类型内按 {@code sortNo} 升序展示，顺序即管理端数组顺序。
 */
@TableName("pms_spu_image")
public class SpuImage {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long spuId;

    /** 图片地址：http(s):// 或站内相对路径（以 / 开头） */
    private String url;

    /** 类型：1 相册 2 详情图 */
    private Integer type;

    /** 同类型内排序，从 0 开始 */
    private Integer sortNo;

    private Long tenantId;

    private LocalDateTime createdAt;

    @TableLogic
    private Integer deleted;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getSpuId() {
        return spuId;
    }

    public void setSpuId(Long spuId) {
        this.spuId = spuId;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public Integer getType() {
        return type;
    }

    public void setType(Integer type) {
        this.type = type;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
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

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }
}
