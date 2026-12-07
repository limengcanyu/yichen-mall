package com.yichen.mall.product.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 创建分类请求。
 */
public class CategoryCreateRequest {

    @NotBlank(message = "分类名称不能为空")
    private String name;

    /** 父分类 ID，0 表示顶级 */
    private Long parentId = 0L;

    private Integer sort = 0;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Long getParentId() {
        return parentId;
    }

    public void setParentId(Long parentId) {
        this.parentId = parentId;
    }

    public Integer getSort() {
        return sort;
    }

    public void setSort(Integer sort) {
        this.sort = sort;
    }
}
