package com.yichen.mall.trade.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Mock 物流渠道单测：节点偏移固定、只返回已经发生的节点、同一运单文案稳定。
 */
class MockLogisticsChannelTest {

    private final MockLogisticsChannel channel = new MockLogisticsChannel();

    @Test
    void returnsFourNodesAfterThirtyOneHours() {
        LocalDateTime shipTime = LocalDateTime.now().minusHours(31);
        List<LogisticsChannel.TraceNode> nodes = channel.query("顺丰", "SF1234567890", shipTime);
        assertEquals(4, nodes.size());
        assertEquals("PICKED", nodes.get(0).statusCode());
        assertEquals("DELIVERING", nodes.get(nodes.size() - 1).statusCode());
        for (int i = 1; i < nodes.size(); i++) {
            assertTrue(nodes.get(i).time().isAfter(nodes.get(i - 1).time()));
        }
    }

    @Test
    void includesSignedAfterThirtySixHours() {
        LocalDateTime shipTime = LocalDateTime.now().minusHours(40);
        List<LogisticsChannel.TraceNode> nodes = channel.query("顺丰", "SF1234567891", shipTime);
        assertEquals(5, nodes.size());
        assertEquals("SIGNED", nodes.get(nodes.size() - 1).statusCode());
    }

    @Test
    void returnsOnlyPickedWithinFirstHours() {
        LocalDateTime shipTime = LocalDateTime.now().minusHours(1);
        List<LogisticsChannel.TraceNode> nodes = channel.query("顺丰", "SF1234567890", shipTime);
        assertEquals(1, nodes.size());
        assertEquals("PICKED", nodes.get(0).statusCode());
    }

    @Test
    void neverReturnsFutureNodes() {
        LocalDateTime now = LocalDateTime.now();
        List<LogisticsChannel.TraceNode> nodes = channel.query("顺丰", "SF1234567890", now.minusMinutes(5));
        assertTrue(nodes.stream().allMatch(node -> !node.time().isAfter(LocalDateTime.now())));
    }

    @Test
    void isDeterministicForSameTrackingNo() {
        LocalDateTime shipTime = LocalDateTime.now().minusHours(20);
        List<LogisticsChannel.TraceNode> first = channel.query("顺丰", "SF0000000002", shipTime);
        List<LogisticsChannel.TraceNode> second = channel.query("顺丰", "SF0000000002", shipTime);
        assertEquals(first.stream().map(LogisticsChannel.TraceNode::description).toList(),
                second.stream().map(LogisticsChannel.TraceNode::description).toList());
    }

    @Test
    void clampsFutureShipTimeToNow() {
        List<LogisticsChannel.TraceNode> nodes = channel.query("顺丰", "SF1234567890", LocalDateTime.now().plusMinutes(5));
        assertEquals(1, nodes.size());
        assertEquals("PICKED", nodes.get(0).statusCode());
        assertTrue(!nodes.get(0).time().isAfter(LocalDateTime.now()));
    }

    @Test
    void returnsEmptyWithoutShipTime() {
        assertTrue(channel.query("顺丰", "SF1234567890", null).isEmpty());
    }

    @Test
    void originDependsOnTrackingNoParity() {
        assertEquals("南阳", MockLogisticsChannel.originOf("SF1000000000"));
        assertEquals("郑州", MockLogisticsChannel.originOf("SF1000000001"));
        assertEquals("南阳", MockLogisticsChannel.originOf(null));
    }

    @Test
    void exposesMockCode() {
        assertEquals("MOCK", channel.code());
    }
}
