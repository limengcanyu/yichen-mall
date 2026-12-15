package com.yichen.mall.trade.support;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 订单号生成器单测：格式固定、单实例内批量生成不重复。
 */
class OrderNoGeneratorTest {

    @Test
    void formatIsTimestampWithSequence() {
        String no = OrderNoGenerator.next();

        assertTrue(no.matches("Y\\d{17}\\d{5}"), "订单号格式应为 Y + 17 位毫秒时间 + 5 位序号：" + no);
        assertTrue(no.length() <= 32, "订单号长度必须适配 oms_order.order_no VARCHAR(32)");
    }

    @Test
    void generatesUniqueNumbersInBurst() {
        Set<String> seen = new HashSet<>();

        for (int i = 0; i < 10_000; i++) {
            String no = OrderNoGenerator.next();
            assertTrue(seen.add(no), "批量生成出现重复订单号：" + no);
        }
    }
}
