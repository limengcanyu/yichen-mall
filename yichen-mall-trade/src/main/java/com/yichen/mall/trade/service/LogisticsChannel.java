package com.yichen.mall.trade.service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 物流渠道（依赖倒置：交易域只声明「按运单查轨迹」，具体渠道后置）。
 *
 * <p>当前实现只有 {@link MockLogisticsChannel}；接真实快递（顺丰/快递鸟等）时新增一个实现即可，
 * 上层 {@link LogisticsTraceService} 的落库、节流、终态判断全部不变。
 */
public interface LogisticsChannel {

    /** 渠道编码，日志与排查用，如 MOCK。 */
    String code();

    /**
     * 查询某运单的轨迹节点。
     *
     * @param company    承运商名称
     * @param trackingNo 运单号
     * @param shipTime   发货时间（Mock 渠道按此偏移生成节点；真实渠道可忽略）
     * @return 按时间升序的节点；可能为空，调用方负责去重与展示排序
     */
    List<TraceNode> query(String company, String trackingNo, LocalDateTime shipTime);

    /**
     * 轨迹节点。
     *
     * @param time       节点时间
     * @param statusCode PICKED / TRANSIT / DELIVERING / SIGNED / EXCEPTION
     * @param description 节点文案
     * @param location   节点地点，可空
     */
    record TraceNode(LocalDateTime time, String statusCode, String description, String location) {
    }
}
