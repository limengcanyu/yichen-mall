package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;

/**
 * 资金结账的请求体（M75）。
 *
 * <p>边界先在 DTO 拦一道（{@code code 400}），服务层管业务规则：
 * 区间不得含未来日期、最长 366 天、同一账户同一日期不能被两批覆盖、重开只允许剥最后一期。
 */
public final class AccountCloseRequests {

    private AccountCloseRequests() {
    }

    /**
     * 建结账批次。{@code accountIds} 留空 = 全部启用账户；
     * 显式指定时可以包含停用账户（停用也要结账——它同样不许往回记账），但全部停用时拒绝。
     */
    public record Save(
            @Schema(description = "要结账的账户 ID 列表；留空 = 全部启用账户", example = "[1,2,3]")
            @Size(max = 50, message = "一次最多结 50 个账户") List<Long> accountIds,
            @Schema(description = "区间起（含），不得晚于今天", example = "2026-12-01")
            @NotNull(message = "请选择结账起始日") LocalDate from,
            @Schema(description = "区间止（含），不得晚于今天", example = "2026-12-31")
            @NotNull(message = "请选择结账截止日") LocalDate to,
            @Schema(description = "备注，最多 255 字", example = "12 月账")
            @Size(max = 255, message = "备注最多 255 字") String remark) {
    }

    /** 反结账：原因必填、最多 100 字（落库留痕，审计要看「为什么重开」）。 */
    public record Reopen(
            @Schema(description = "反结账原因，必填，最多 100 字", example = "有一笔付款记错了日期")
            @Size(max = 100, message = "反结账原因最多 100 字") String reason) {
    }
}
