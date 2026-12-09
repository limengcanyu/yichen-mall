package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.mapper.OrderMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 游客资产回收：把游客态的购物车与历史订单归属迁移到会员账号。
 *
 * <p>游客身份由 clientId 稳定哈希得到负数 userId，与会员自增 ID（正数）天然隔离。
 * 仅当来源是负数 userId 时才允许迁移，避免伪造正值 ID 窃取其他会员数据。
 */
@Service
public class GuestDataMergeService {

    private static final Logger log = LoggerFactory.getLogger(GuestDataMergeService.class);

    private final CartService cartService;
    private final OrderMapper orderMapper;

    public GuestDataMergeService(CartService cartService, OrderMapper orderMapper) {
        this.cartService = cartService;
        this.orderMapper = orderMapper;
    }

    /**
     * 迁移游客资产到会员。
     *
     * @param guestUserId  游客 userId（必须为负数，否则视为非法请求直接忽略）
     * @param memberUserId 目标会员 ID
     * @return 迁移结果摘要
     */
    @Transactional(rollbackFor = Exception.class)
    public MergeResult mergeInto(Long guestUserId, Long memberUserId) {
        if (guestUserId == null || memberUserId == null || guestUserId >= 0
                || guestUserId.equals(memberUserId)) {
            return new MergeResult(0, 0);
        }
        int cartLines = cartService.merge(guestUserId, memberUserId);
        int orders = orderMapper.update(null, new LambdaUpdateWrapper<Order>()
                .eq(Order::getUserId, guestUserId)
                .set(Order::getUserId, memberUserId));
        if (cartLines > 0 || orders > 0) {
            log.info("游客资产迁移完成：guestUserId={} -> memberId={}，购物车 {} 条，订单 {} 单",
                    guestUserId, memberUserId, cartLines, orders);
        }
        return new MergeResult(cartLines, orders);
    }

    /** 迁移结果：购物车条目数、订单数。 */
    public record MergeResult(int cartLines, int orders) {
    }
}
