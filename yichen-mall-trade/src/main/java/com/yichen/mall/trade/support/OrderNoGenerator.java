package com.yichen.mall.trade.support;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 订单号生成器：`Y + 毫秒级时间(17) + 5 位进程内自增序号`，共 23 位。
 *
 * <p>原实现是「秒级时间 + 4 位随机数」，同一秒并发下单或多实例同时下单时
 * 有真实碰撞概率，命中 `uk_order_no` 直接 500。这里用毫秒时间 + 自增序号
 * 消除单实例内的碰撞；跨实例的同毫秒碰撞由订单插入的有限重试兜底。
 */
public final class OrderNoGenerator {

    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");
    private static final int SEQ_MOD = 100_000;
    private static final AtomicInteger SEQ = new AtomicInteger();

    private OrderNoGenerator() {
    }

    public static String next() {
        int seq = Math.floorMod(SEQ.getAndIncrement(), SEQ_MOD);
        return "Y" + LocalDateTime.now().format(TS_FMT) + String.format(Locale.ROOT, "%05d", seq);
    }
}
