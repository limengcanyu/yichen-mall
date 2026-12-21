package com.yichen.mall.trade.service;

import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Mock 物流渠道：按发货时间偏移生成确定性节点，只返回已经发生的节点。
 *
 * <p>定位与 M3 的 {@code MockPaymentChannel} 一致——先把整条链路（查询 → 落库 → 节流 → 展示）跑通，
 * 接真实快递时只换实现。节点偏移固定，e2e 可以用 SQL 前移 {@code ship_time} 来验证节点递增。
 */
@Component
public class MockLogisticsChannel implements LogisticsChannel {

    /** 渠道编码：落库与日志用。 */
    public static final String CODE = "MOCK";

    /** 发货城市（运单号末位为偶数时）。 */
    private static final String ORIGIN_A = "南阳";
    /** 发货城市（运单号末位为奇数时）。 */
    private static final String ORIGIN_B = "郑州";
    /** 转运中心。 */
    private static final String HUB = "郑州转运中心";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public List<TraceNode> query(String company, String trackingNo, LocalDateTime shipTime) {
        if (shipTime == null) {
            return List.of();
        }
        LocalDateTime now = LocalDateTime.now();
        // 发货时间可能比应用时钟晚一瞬（MySQL DATETIME 无小数秒会四舍五入），夹到当前时间避免首个节点“未来”
        LocalDateTime base = shipTime.isAfter(now) ? now : shipTime;
        String origin = originOf(trackingNo);
        List<TraceNode> all = new ArrayList<>();
        all.add(new TraceNode(base, "PICKED", "快件已揽收，揽收员 张师傅", origin));
        all.add(new TraceNode(base.plusHours(6), "TRANSIT", "快件已发出，下一站 " + HUB, origin));
        all.add(new TraceNode(base.plusHours(18), "TRANSIT", "快件已到达 " + HUB, HUB));
        all.add(new TraceNode(base.plusHours(30), "DELIVERING",
                "快件派送中，派送员 李师傅，请保持电话畅通", HUB));
        all.add(new TraceNode(base.plusHours(36), "SIGNED", "快件已签收，签收人：本人", HUB));
        return all.stream().filter(node -> !node.time().isAfter(now)).toList();
    }

    /**
     * 发货城市：运单号最后一位是偶数取南阳、奇数取郑州，保证同一运单每次查询文案一致。
     * 单号为空时固定南阳。
     */
    static String originOf(String trackingNo) {
        if (trackingNo == null || trackingNo.isEmpty()) {
            return ORIGIN_A;
        }
        char last = trackingNo.charAt(trackingNo.length() - 1);
        if (Character.isDigit(last)) {
            return (last - '0') % 2 == 0 ? ORIGIN_A : ORIGIN_B;
        }
        return (last % 2 == 0) ? ORIGIN_A : ORIGIN_B;
    }
}
