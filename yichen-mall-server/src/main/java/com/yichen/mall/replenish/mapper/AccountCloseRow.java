package com.yichen.mall.replenish.mapper;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 结账批次列表行（M75）。
 *
 * <p>{@code accountCount} 用批次上的冗余计数（列表不去数明细，同 M47 的 {@code itemCount} 思路）。
 * {@code statusLabel} 由 {@code AccountCloseViews.statusLabelOf} 唯一给出，这里不存文案。
 */
public record AccountCloseRow(
        Long id,
        String closeNo,
        LocalDate periodFrom,
        LocalDate periodTo,
        Integer scope,
        Integer accountCount,
        Integer status,
        String createdBy,
        LocalDateTime createdAt,
        String reopenedBy,
        LocalDateTime reopenedAt,
        String reopenReason,
        String remark) {
}
