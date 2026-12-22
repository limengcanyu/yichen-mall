package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.entity.Refund;
import com.yichen.mall.trade.entity.ReturnTrace;
import com.yichen.mall.trade.mapper.RefundMapper;
import com.yichen.mall.trade.mapper.ReturnTraceMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 退货物流轨迹服务（M38）：买家寄回商品的包裹轨迹。
 *
 * <p>与发货轨迹 {@link LogisticsTraceService} 平级、共用同一套口径（渠道抽象、读时懒同步、
 * {@code refresh-minutes} 节流、唯一键幂等、异常只 warn），差异只有两点：
 * <ul>
 *   <li>维度是售后单而不是包裹：一售后单只有一条退货物流，视图是单条而不是 packages 数组；</li>
 *   <li>终态是「商家已收货」（{@code receive_time} 非空），而不是某个轨迹状态码 —— Mock 渠道的
 *       SIGNED 是时间算出来的，用它判终态会让演示数据停止推进。</li>
 * </ul>
 */
@Service
public class ReturnTraceService {

    private static final Logger log = LoggerFactory.getLogger(ReturnTraceService.class);

    /** 单店租户；自定义 INSERT 需要显式带 tenant_id（插件会跳过已含该列的语句）。 */

    /** 退货退款。 */
    private static final int TYPE_REFUND_RETURN = 2;
    /** 换货。 */
    private static final int TYPE_EXCHANGE = 3;

    private final RefundMapper refundMapper;
    private final ReturnTraceMapper returnTraceMapper;
    private final LogisticsChannel logisticsChannel;
    private final int refreshMinutes;

    public ReturnTraceService(RefundMapper refundMapper,
                              ReturnTraceMapper returnTraceMapper,
                              LogisticsChannel logisticsChannel,
                              @Value("${yichen.mall.logistics.refresh-minutes:10}") int refreshMinutes) {
        this.refundMapper = refundMapper;
        this.returnTraceMapper = returnTraceMapper;
        this.logisticsChannel = logisticsChannel;
        this.refreshMinutes = refreshMinutes;
    }

    /** 买家查自己售后单的退货轨迹；非本人一律按「售后单不存在」处理。 */
    public Map<String, Object> buyerTraces(Long userId, Long refundId) {
        Refund refund = refundMapper.selectById(refundId);
        if (refund == null || !refund.getUserId().equals(userId)) {
            throw new BizException("售后单不存在");
        }
        return traces(refund, false);
    }

    /** 管理端查任意售后单的退货轨迹（懒同步）。 */
    public Map<String, Object> adminTraces(Long refundId) {
        return traces(requireRefund(refundId), false);
    }

    /** 管理端强制同步：忽略节流窗口，已收货的售后单仍跳过；{@code added} 为本次新增节点数。 */
    public Map<String, Object> sync(Long refundId) {
        return traces(requireRefund(refundId), true);
    }

    private Refund requireRefund(Long refundId) {
        Refund refund = refundMapper.selectById(refundId);
        if (refund == null) {
            throw new BizException("售后单不存在");
        }
        return refund;
    }

    private Map<String, Object> traces(Refund refund, boolean force) {
        List<ReturnTrace> nodes = listNodes(refund.getId());
        boolean received = refund.getReceiveTime() != null;
        boolean tracked = trackable(refund);
        int added = 0;
        if (tracked && !received && (force || needSync(refund))) {
            added += sync(refund);
            nodes = listNodes(refund.getId());
        }
        Map<String, Object> result = view(refund, nodes, received, tracked);
        result.put("added", added);
        return result;
    }

    /** 只有退货退款与换货、且买家填过单号与寄出时间，才存在可查的退货包裹。 */
    private boolean trackable(Refund refund) {
        Integer type = refund.getRefundType();
        boolean returnType = type != null && (type == TYPE_REFUND_RETURN || type == TYPE_EXCHANGE);
        return returnType
                && refund.getReturnTrackingNo() != null && !refund.getReturnTrackingNo().isBlank()
                && refund.getReturnTime() != null;
    }

    /** 一次同步：拉渠道 → 幂等落库 → 记录同步时间；异常只 warn，返回 0。 */
    private int sync(Refund refund) {
        try {
            List<LogisticsChannel.TraceNode> nodes = logisticsChannel.query(
                    refund.getReturnCompany(), refund.getReturnTrackingNo(), refund.getReturnTime());
            if (nodes.isEmpty()) {
                // 渠道暂时没有节点：不记同步时间，下次读还会重试
                return 0;
            }
            int added = 0;
            for (LogisticsChannel.TraceNode node : nodes) {
                ReturnTrace row = new ReturnTrace();
                row.setTenantId(TenantContext.getTenantId());
                row.setRefundId(refund.getId());
                row.setRefundNo(refund.getRefundNo());
                row.setNodeTime(node.time());
                row.setStatusCode(node.statusCode());
                row.setDescription(node.description());
                row.setLocation(node.location());
                added += returnTraceMapper.insertIgnore(row);
            }
            // 同步成功才记时间；同时回写内存对象，让本次响应的 syncedAt 就是这次同步的时刻
            LocalDateTime syncedAt = LocalDateTime.now();
            refundMapper.touchReturnTraceSyncedAt(refund.getId(), syncedAt);
            refund.setReturnTraceSyncedAt(syncedAt);
            return added;
        } catch (Exception ex) {
            log.warn("退货轨迹同步失败，沿用已有缓存 refundNo={}", refund.getRefundNo(), ex);
            return 0;
        }
    }

    private boolean needSync(Refund refund) {
        if (refreshMinutes <= 0) {
            return true;
        }
        LocalDateTime syncedAt = refund.getReturnTraceSyncedAt();
        return syncedAt == null || syncedAt.isBefore(LocalDateTime.now().minusMinutes(refreshMinutes));
    }

    private List<ReturnTrace> listNodes(Long refundId) {
        return returnTraceMapper.selectList(new LambdaQueryWrapper<ReturnTrace>()
                .eq(ReturnTrace::getRefundId, refundId)
                .orderByDesc(ReturnTrace::getNodeTime)
                .orderByDesc(ReturnTrace::getId));
    }

    /** 单条视图：最新节点决定 {@code statusCode/statusText}，节点时间倒序。 */
    private Map<String, Object> view(Refund refund, List<ReturnTrace> nodes, boolean received, boolean tracked) {
        List<ReturnTrace> sorted = new ArrayList<>(nodes);
        sorted.sort(Comparator.comparing(ReturnTrace::getNodeTime)
                .thenComparing(node -> LogisticsTraceService.priority(node.getStatusCode()),
                        Comparator.reverseOrder())
                .reversed());
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("refundId", refund.getId());
        map.put("refundNo", refund.getRefundNo());
        map.put("refundType", refund.getRefundType());
        map.put("company", refund.getReturnCompany());
        map.put("trackingNo", refund.getReturnTrackingNo());
        map.put("returnTime", refund.getReturnTime());
        map.put("receiveTime", refund.getReceiveTime());
        map.put("received", received);
        map.put("trackable", tracked);
        map.put("syncedAt", refund.getReturnTraceSyncedAt());
        String statusCode = sorted.isEmpty() ? null : sorted.get(0).getStatusCode();
        map.put("statusCode", statusCode);
        map.put("statusText", statusCode == null ? waitingText(refund, received, tracked) : statusText(statusCode));
        List<Map<String, Object>> nodeMaps = new ArrayList<>();
        for (ReturnTrace node : sorted) {
            Map<String, Object> nodeMap = new LinkedHashMap<>();
            nodeMap.put("nodeTime", node.getNodeTime());
            nodeMap.put("statusCode", node.getStatusCode());
            nodeMap.put("description", node.getDescription());
            nodeMap.put("location", node.getLocation());
            nodeMaps.add(nodeMap);
        }
        map.put("nodes", nodeMaps);
        return map;
    }

    /** 无节点时的兜底文案：区分「不需要寄回 / 还没填单号 / 等寄出 / 已寄出等揽收 / 商家已收货」。 */
    private String waitingText(Refund refund, boolean received, boolean tracked) {
        if (received) {
            return "商家已收货";
        }
        Integer type = refund.getRefundType();
        boolean returnType = type != null && (type == TYPE_REFUND_RETURN || type == TYPE_EXCHANGE);
        if (!returnType) {
            return "仅退款无需寄回";
        }
        if (refund.getReturnTrackingNo() == null || refund.getReturnTrackingNo().isBlank()) {
            return "尚未填写退货单号";
        }
        if (!tracked) {
            return "等待买家寄出";
        }
        return "已寄出，等待揽收";
    }

    /**
     * 退货语境的状态文案：与发货轨迹不同 —— PICKED 是「买家寄出」、SIGNED 是「商家签收」。
     * 节点权重与排序复用 {@link LogisticsTraceService#priority(String)}，不另写一份。
     */
    static String statusText(String statusCode) {
        return switch (statusCode) {
            case "PICKED" -> "买家已寄出";
            case "TRANSIT" -> "运输中";
            case "DELIVERING" -> "派送中";
            case "SIGNED" -> "商家已签收";
            case "EXCEPTION" -> "异常";
            default -> "已寄出";
        };
    }
}
