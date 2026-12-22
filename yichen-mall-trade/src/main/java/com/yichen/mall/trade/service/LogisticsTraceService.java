package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderPackage;
import com.yichen.mall.trade.entity.ShipTrace;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.OrderPackageMapper;
import com.yichen.mall.trade.mapper.ShipTraceMapper;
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
 * 物流轨迹服务：读时懒同步 + 落库缓存 + 按包裹组装视图。
 *
 * <p>口径：
 * <ul>
 *   <li>包裹 {@code trace_synced_at} 为空、或早于 {@code refresh-minutes}（默认 10 分钟）才拉渠道；</li>
 *   <li>已有 SIGNED 节点的包裹是终态，不再拉渠道（真实渠道按次计费）；</li>
 *   <li>渠道异常只 warn 并返回已有缓存，不让订单详情因物流查询失败而打不开；</li>
 *   <li>节点按时间倒序、同时间按状态优先级兜底；历史订单（无包裹行）返回空节点 + {@code legacy=true}。</li>
 * </ul>
 */
@Service
public class LogisticsTraceService {

    private static final Logger log = LoggerFactory.getLogger(LogisticsTraceService.class);

    /** 单店租户；自定义 INSERT 需要显式带 tenant_id（插件会跳过已含该列的语句）。 */

    private final OrderMapper orderMapper;
    private final OrderPackageMapper orderPackageMapper;
    private final ShipTraceMapper shipTraceMapper;
    private final LogisticsChannel logisticsChannel;
    private final int refreshMinutes;

    public LogisticsTraceService(OrderMapper orderMapper,
                                 OrderPackageMapper orderPackageMapper,
                                 ShipTraceMapper shipTraceMapper,
                                 LogisticsChannel logisticsChannel,
                                 @Value("${yichen.mall.logistics.refresh-minutes:10}") int refreshMinutes) {
        this.orderMapper = orderMapper;
        this.orderPackageMapper = orderPackageMapper;
        this.shipTraceMapper = shipTraceMapper;
        this.logisticsChannel = logisticsChannel;
        this.refreshMinutes = refreshMinutes;
    }

    /** 买家查自己订单的轨迹；非本人订单一律按「订单不存在」处理。 */
    public Map<String, Object> buyerTraces(Long userId, Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw new BizException("订单不存在");
        }
        return traces(order, false);
    }

    /** 管理端查任意订单的轨迹（懒同步）。 */
    public Map<String, Object> adminTraces(Long orderId) {
        return traces(requireOrder(orderId), false);
    }

    /** 管理端强制同步：忽略节流窗口，已签收包裹仍跳过；{@code added} 为本次新增节点数。 */
    public Map<String, Object> syncAll(Long orderId) {
        return traces(requireOrder(orderId), true);
    }

    private Order requireOrder(Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException("订单不存在");
        }
        return order;
    }

    private Map<String, Object> traces(Order order, boolean force) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("orderId", order.getId());
        result.put("orderNo", order.getOrderNo());
        List<Map<String, Object>> list = new ArrayList<>();
        int added = 0;
        List<OrderPackage> packages = orderPackageMapper.selectList(
                new LambdaQueryWrapper<OrderPackage>()
                        .eq(OrderPackage::getOrderId, order.getId())
                        .orderByAsc(OrderPackage::getSeq));
        if (packages.isEmpty()) {
            if (order.getShipNo() != null) {
                list.add(legacyView(order));
            }
            result.put("packages", list);
            result.put("added", added);
            return result;
        }
        for (OrderPackage pack : packages) {
            List<ShipTrace> nodes = listNodes(pack.getId());
            boolean signed = hasSigned(nodes);
            if (!signed && (force || needSync(pack))) {
                added += sync(pack);
                nodes = listNodes(pack.getId());
                signed = hasSigned(nodes);
            }
            list.add(packageView(pack, nodes, signed));
        }
        result.put("packages", list);
        result.put("added", added);
        return result;
    }

    /** 一次同步：拉渠道 → 幂等落库 → 记录同步时间；异常只 warn，返回 0。 */
    private int sync(OrderPackage pack) {
        try {
            List<LogisticsChannel.TraceNode> nodes = logisticsChannel.query(
                    pack.getCompany(), pack.getTrackingNo(), pack.getShipTime());
            if (nodes.isEmpty()) {
                // 渠道暂时没有节点（例如发货时间刚落在“未来”一瞬）：不记同步时间，下次读还会重试
                return 0;
            }
            int added = 0;
            for (LogisticsChannel.TraceNode node : nodes) {
                ShipTrace row = new ShipTrace();
                row.setTenantId(TenantContext.getTenantId());
                row.setPackageId(pack.getId());
                row.setPackageNo(pack.getPackageNo());
                row.setNodeTime(node.time());
                row.setStatusCode(node.statusCode());
                row.setDescription(node.description());
                row.setLocation(node.location());
                added += shipTraceMapper.insertIgnore(row);
            }
            orderPackageMapper.touchTraceSyncedAt(pack.getId(), LocalDateTime.now());
            return added;
        } catch (Exception ex) {
            log.warn("物流轨迹同步失败，沿用已有缓存 packageNo={}", pack.getPackageNo(), ex);
            return 0;
        }
    }

    private boolean needSync(OrderPackage pack) {
        if (refreshMinutes <= 0) {
            return true;
        }
        LocalDateTime syncedAt = pack.getTraceSyncedAt();
        return syncedAt == null || syncedAt.isBefore(LocalDateTime.now().minusMinutes(refreshMinutes));
    }

    private List<ShipTrace> listNodes(Long packageId) {
        return shipTraceMapper.selectList(new LambdaQueryWrapper<ShipTrace>()
                .eq(ShipTrace::getPackageId, packageId)
                .orderByDesc(ShipTrace::getNodeTime)
                .orderByDesc(ShipTrace::getId));
    }

    private boolean hasSigned(List<ShipTrace> nodes) {
        return nodes.stream().anyMatch(node -> "SIGNED".equals(node.getStatusCode()));
    }

    /** 包裹视图：最新节点决定 {@code statusCode/statusText}，节点时间倒序。 */
    private Map<String, Object> packageView(OrderPackage pack, List<ShipTrace> nodes, boolean signed) {
        List<ShipTrace> sorted = new ArrayList<>(nodes);
        sorted.sort(Comparator.comparing(ShipTrace::getNodeTime)
                .thenComparing(node -> priority(node.getStatusCode()), Comparator.reverseOrder())
                .reversed());
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("packageId", pack.getId());
        map.put("packageNo", pack.getPackageNo());
        map.put("seq", pack.getSeq());
        map.put("company", pack.getCompany());
        map.put("trackingNo", pack.getTrackingNo());
        map.put("shipTime", pack.getShipTime());
        map.put("itemCount", pack.getItemCount());
        map.put("legacy", false);
        map.put("signed", signed);
        map.put("syncedAt", pack.getTraceSyncedAt());
        String statusCode = sorted.isEmpty() ? null : sorted.get(0).getStatusCode();
        map.put("statusCode", statusCode);
        map.put("statusText", statusCode == null ? waitingText(pack.getShipTime()) : statusText(statusCode));
        List<Map<String, Object>> nodeMaps = new ArrayList<>();
        for (ShipTrace node : sorted) {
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

    /** 历史订单没有包裹行：用订单级承运商/单号给一个占位包裹，节点为空。 */
    private Map<String, Object> legacyView(Order order) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("packageId", null);
        map.put("packageNo", null);
        map.put("seq", 1);
        map.put("company", order.getShipCompany());
        map.put("trackingNo", order.getShipNo());
        map.put("shipTime", order.getShipTime());
        map.put("itemCount", null);
        map.put("legacy", true);
        map.put("signed", false);
        map.put("syncedAt", null);
        map.put("statusCode", null);
        map.put("statusText", "历史订单，暂无轨迹");
        map.put("nodes", List.of());
        return map;
    }

    private String waitingText(LocalDateTime shipTime) {
        return shipTime == null ? "待发货" : "已发货，等待揽收";
    }

    /** 状态文案：与 H5/管理端的展示口径一致。 */
    static String statusText(String statusCode) {
        return switch (statusCode) {
            case "PICKED" -> "已揽收";
            case "TRANSIT" -> "运输中";
            case "DELIVERING" -> "派送中";
            case "SIGNED" -> "已签收";
            case "EXCEPTION" -> "异常";
            default -> "已发货";
        };
    }

    /** 同一时间的节点排序权重：签收 > 派送中 > 运输中 > 已揽收 > 异常。 */
    static int priority(String statusCode) {
        if (statusCode == null) {
            return 0;
        }
        return switch (statusCode) {
            case "SIGNED" -> 5;
            case "DELIVERING" -> 4;
            case "TRANSIT" -> 3;
            case "PICKED" -> 2;
            case "EXCEPTION" -> 1;
            default -> 0;
        };
    }
}
