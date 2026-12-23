package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.BatchRefundItem;
import com.yichen.mall.trade.dto.BatchRefundRejectRequest;
import com.yichen.mall.trade.dto.BatchRefundRequest;
import com.yichen.mall.trade.dto.BatchRefundResult;
import com.yichen.mall.trade.dto.RefundRejectRequest;
import com.yichen.mall.trade.entity.Refund;
import com.yichen.mall.trade.enums.RefundStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 管理端售后批量处理：批量同意 / 批量拒绝 / 批量确认收货。
 *
 * <p><b>刻意不加 {@code @Transactional}</b>：售后每张单是一笔独立业务，
 * 20 单里有 1 单状态刚被别人抢走，不该让另外 19 单一起回滚。
 * 本类只做编排——状态预检 → 逐单调 {@link RefundService}（各自带事务）→ 汇总结果，
 * 因此天然是「逐单独立事务、允许部分成功」。
 *
 * <p>退款金额、额度释放、订单状态回退、库存回补、券与积分、退款单号这些逻辑
 * 一律只在 {@link RefundService} 里存在一份，本类不得注入
 * {@code OrderMapper} / {@code RefundMapper} 去写任何状态（由
 * {@code BatchRefundServiceRulesTest} 用反射守住）。
 */
@Service
public class BatchRefundService {

    /** 单次上限：再多应拆轮次处理，不把一次请求做成后台任务。 */
    public static final int MAX_BATCH = 50;

    private static final Logger log = LoggerFactory.getLogger(BatchRefundService.class);

    private final RefundService refundService;

    public BatchRefundService(RefundService refundService) {
        this.refundService = refundService;
    }

    /** 批量同意：只处理「待审核」(0)，仅退款直接退款、退货退款/换货转「待买家退货」(4)。 */
    public BatchRefundResult approve(BatchRefundRequest request, String operator) {
        return run(request == null ? null : request.getIds(), RefundStatus.PENDING, "同意",
                id -> refundService.approve(id, operator));
    }

    /**
     * 批量拒绝：只处理「待审核」(0)，理由对整批生效。
     *
     * <p>「待商家收货」的验货不符仍走单笔拒绝——那需要逐单看货，批量没有意义。
     */
    public BatchRefundResult reject(BatchRefundRejectRequest request, String operator) {
        List<Long> ids = request == null ? null : request.getIds();
        String reason = request == null || request.getRejectReason() == null
                ? "" : request.getRejectReason().trim();
        if (reason.length() < 2 || reason.length() > 200) {
            throw new BizException("拒绝理由需 2~200 字");
        }
        RefundRejectRequest single = new RefundRejectRequest();
        single.setRejectReason(reason);
        return run(ids, RefundStatus.PENDING, "拒绝", id -> refundService.reject(id, single, operator));
    }

    /** 批量确认收货：只处理「待商家收货」(5)，换货按差价方向分流 6 / 8 由单笔服务决定。 */
    public BatchRefundResult receive(BatchRefundRequest request, String operator) {
        return run(request == null ? null : request.getIds(), RefundStatus.WAIT_RECEIVE, "确认收货",
                id -> refundService.receive(id, operator));
    }

    private BatchRefundResult run(List<Long> rawIds, RefundStatus expected, String action,
                                  Consumer<Long> actor) {
        List<Long> ids = normalize(rawIds);
        Map<Long, Refund> before = refundService.loadByIds(ids);
        List<BatchRefundItem> items = new ArrayList<>(ids.size());
        List<Long> touched = new ArrayList<>();
        for (Long id : ids) {
            Refund refund = before.get(id);
            if (refund == null) {
                items.add(BatchRefundItem.of(id, null, BatchRefundItem.FAILED, null, "售后单不存在"));
                continue;
            }
            if (refund.getStatus() == null || refund.getStatus() != expected.getCode()) {
                items.add(BatchRefundItem.of(id, refund.getRefundNo(), BatchRefundItem.SKIPPED,
                        refund.getStatus(), "当前状态为「" + labelOf(refund.getStatus())
                                + "」，不满足「" + expected.getLabel() + "」"));
                continue;
            }
            try {
                actor.accept(id);
                touched.add(id);
                items.add(BatchRefundItem.of(id, refund.getRefundNo(), BatchRefundItem.SUCCESS,
                        null, null));
            } catch (BizException e) {
                items.add(BatchRefundItem.of(id, refund.getRefundNo(), BatchRefundItem.FAILED,
                        refund.getStatus(), e.getMessage()));
            } catch (RuntimeException e) {
                log.warn("批量{}失败：refundId={}", action, id, e);
                items.add(BatchRefundItem.of(id, refund.getRefundNo(), BatchRefundItem.FAILED,
                        refund.getStatus(), "处理失败，请稍后重试"));
            }
        }
        fillSuccessItems(items, touched);
        return BatchRefundResult.of(items);
    }

    /** 成功的单再查一次拿真实结果状态，文案按状态生成（不按类型猜，避免与单笔实现分叉）。 */
    private void fillSuccessItems(List<BatchRefundItem> items, List<Long> touched) {
        if (touched.isEmpty()) {
            return;
        }
        Map<Long, Refund> after = refundService.loadByIds(touched);
        for (BatchRefundItem item : items) {
            if (!BatchRefundItem.SUCCESS.equals(item.getResult())) {
                continue;
            }
            Refund done = after.get(item.getId());
            if (done == null) {
                continue;
            }
            item.setStatusAfter(done.getStatus());
            item.setMessage(messageOf(done.getStatus()));
        }
    }

    private List<Long> normalize(List<Long> rawIds) {
        LinkedHashSet<Long> unique = new LinkedHashSet<>();
        if (rawIds != null) {
            for (Long id : rawIds) {
                if (id != null) {
                    unique.add(id);
                }
            }
        }
        if (unique.isEmpty()) {
            throw new BizException("请选择要处理的售后单");
        }
        if (unique.size() > MAX_BATCH) {
            throw new BizException("一次最多处理 " + MAX_BATCH + " 单");
        }
        return new ArrayList<>(unique);
    }

    private String labelOf(Integer code) {
        if (code == null) {
            return "未知状态";
        }
        for (RefundStatus status : RefundStatus.values()) {
            if (status.getCode() == code) {
                return status.getLabel();
            }
        }
        return "状态" + code;
    }

    private String messageOf(Integer status) {
        if (status == null) {
            return "已处理";
        }
        return switch (status) {
            case 1 -> "已退款";
            case 2 -> "已拒绝";
            case 4 -> "已同意，等待买家退货";
            case 6 -> "已确认收货，等待补发";
            case 7 -> "换货完成";
            case 8 -> "已确认收货，等待买家补款";
            default -> "已处理";
        };
    }
}
