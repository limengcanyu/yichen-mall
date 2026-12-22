package com.yichen.mall.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Map;

/**
 * 新店铺初始化结果：{@code created} 是本次新建的各类数量，{@code skipped} 是已存在被跳过的类别。
 */
@Schema(description = "新店铺初始化结果")
public class TenantBootstrapResult {

    @Schema(description = "店铺 ID", example = "2")
    private final Long tenantId;

    @Schema(description = "本次新建的主数据：类别 -> 条数",
            example = "{\"categories\":3,\"levels\":4}")
    private final Map<String, Integer> created;

    @Schema(description = "已存在而跳过的类别", example = "[\"freightRule\"]")
    private final List<String> skipped;

    public TenantBootstrapResult(Long tenantId, Map<String, Integer> created, List<String> skipped) {
        this.tenantId = tenantId;
        this.created = created;
        this.skipped = skipped;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public Map<String, Integer> getCreated() {
        return created;
    }

    public List<String> getSkipped() {
        return skipped;
    }
}
