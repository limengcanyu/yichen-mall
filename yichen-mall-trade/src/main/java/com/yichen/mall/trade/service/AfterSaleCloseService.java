package com.yichen.mall.trade.service;

import com.yichen.mall.trade.entity.Refund;
import com.yichen.mall.trade.enums.RefundStatus;
import com.yichen.mall.trade.mapper.RefundMapper;
import com.yichen.mall.trade.support.ReturnTimeoutWindow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 售后超时关闭编排（M86）：扫「待买家退货」超期单，逐单交给 {@link RefundService#closeTimeout} 关闭。
 *
 * <p>为什么单独一个类：关闭动作要**逐单事务**（一张失败不拖累其它单，同 M45 批量售后语义），
 * 而 {@code RefundService.closeTimeout} 带 {@code @Transactional}，同类自调会绕过代理。
 * 这里只做「扫描 + 判定 + 编排 + 结果聚合」，额度释放与订单状态回退仍只在
 * {@code RefundService} 里存在一份。
 *
 * <p>{@code dryRun = true} 只读：**不调任何写方法**，返回待关闭清单供管理端预览与 e2e 断言。
 */
@Service
public class AfterSaleCloseService {

    private static final Logger log = LoggerFactory.getLogger(AfterSaleCloseService.class);

    /** 结果三分（同 M45/M46 批量语义）：已关闭 / 预检不过 / 进事务后失败。 */
    public static final String RESULT_SUCCESS = "SUCCESS";
    public static final String RESULT_SKIPPED = "SKIPPED";
    public static final String RESULT_FAILED = "FAILED";

    private final RefundMapper refundMapper;
    private final RefundService refundService;
    private final ReturnTimeoutWindow window;

    public AfterSaleCloseService(RefundMapper refundMapper, RefundService refundService,
                                 ReturnTimeoutWindow window) {
        this.refundMapper = refundMapper;
        this.refundService = refundService;
        this.window = window;
    }

    /** 扫描并（可选）关闭超期售后单；{@code dryRun} 为 true 时只读。 */
    public Map<String, Object> autoClose(boolean dryRun) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime cutoff = window.scanCutoff(now);
        List<Refund> candidates = cutoff == null ? List.of() : refundMapper.selectExpiredWaitReturn(cutoff);
        String reason = window.closeReason();

        List<Map<String, Object>> items = new ArrayList<>();
        int closeable = 0;
        int closed = 0;
        for (Refund refund : candidates) {
            LocalDateTime anchor = anchorOf(refund);
            if (!window.expired(anchor, now)) {
                continue;
            }
            closeable++;
            Map<String, Object> row = viewOf(refund, anchor, reason);
            if (!dryRun) {
                String result = closeOne(refund.getId(), reason);
                row.put("result", result);
                if (RESULT_SUCCESS.equals(result)) {
                    closed++;
                }
            }
            items.add(row);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("dryRun", dryRun);
        result.put("timeoutDays", window.getDays());
        result.put("scanned", candidates.size());
        result.put("closeable", closeable);
        result.put("closed", closed);
        result.put("items", items);
        if (closed > 0) {
            log.info("已自动关闭超时售后单 {} 笔（退货超时 {} 天）", closed, window.getDays());
        }
        return result;
    }

    /**
     * 关一张单：先做状态预检（不改就报 SKIPPED，不下发 UPDATE），再进事务。
     *
     * <p>预检与事务之间仍可能被别人改动（买家刚好填了退货物流），此时 {@code closeTimeout}
     * 抛「状态已变更」，按 FAILED 记一行——同 M45 的口径。
     */
    private String closeOne(Long refundId, String reason) {
        Refund current = refundMapper.selectById(refundId);
        if (current == null || current.getStatus() == null
                || current.getStatus() != RefundStatus.WAIT_RETURN.getCode()) {
            return RESULT_SKIPPED;
        }
        try {
            refundService.closeTimeout(refundId, reason);
            return RESULT_SUCCESS;
        } catch (RuntimeException ex) {
            log.warn("关闭超时售后单 {} 失败：{}", refundId, ex.getMessage());
            return RESULT_FAILED;
        }
    }

    /** 锚点：优先审核时间，历史脏数据兜更新时间（与 Mapper 的 {@code COALESCE} 同口径）。 */
    private LocalDateTime anchorOf(Refund refund) {
        return refund.getAuditTime() != null ? refund.getAuditTime() : refund.getUpdatedAt();
    }

    private Map<String, Object> viewOf(Refund refund, LocalDateTime anchor, String reason) {
        LocalDate deadline = window.deadline(anchor);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", refund.getId());
        row.put("refundNo", refund.getRefundNo());
        row.put("orderNo", refund.getOrderNo());
        int type = refund.getRefundType() == null ? RefundService.TYPE_ONLY_REFUND : refund.getRefundType();
        row.put("type", type);
        row.put("typeLabel", refundService.typeLabel(type));
        row.put("status", refund.getStatus());
        row.put("statusLabel", RefundStatus.of(refund.getStatus()).getLabel());
        row.put("quantityTotal", refund.getQuantityTotal());
        row.put("amount", refund.getAmount());
        row.put("anchor", anchor);
        row.put("deadline", deadline);
        row.put("overdueDays", window.overdueDays(anchor, LocalDateTime.now()));
        row.put("reason", reason);
        return row;
    }
}
