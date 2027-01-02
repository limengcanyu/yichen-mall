package com.yichen.mall.payment;

import com.yichen.mall.framework.notice.service.NoticeService;
import com.yichen.mall.payment.entity.PayRecord;
import com.yichen.mall.payment.enums.PayRecordStatus;
import com.yichen.mall.payment.mapper.PayRecordMapper;
import com.yichen.mall.payment.service.NotifyReplayGuard;
import com.yichen.mall.payment.service.PaymentService;
import com.yichen.mall.payment.spi.PayAccountResolver;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 回款归户（M73）在支付成功链路上的四条行为：
 *
 * <ol>
 *   <li>渠道绑了账户 → 按 {@code bindAccount} 条件更新写入 id 与名称快照；</li>
 *   <li>渠道没绑 → 直接跳过，不写库也不报错；</li>
 *   <li>解析实现抛异常 / 未装配 → <b>只 warn，不阻断支付</b>（钱已经收了，不能回滚）；</li>
 *   <li>归户只写 {@code account_id IS NULL} 的行，重复回调不会覆盖首次归户（SQL 里保证，见 mapper 注释）。</li>
 * </ol>
 */
class PaymentAccountBindTest {

    private static final String PAY_NO = "P202612291200000009";
    private static final Long USER_ID = 9L;
    private static final Long ORDER_ID = 100L;
    private static final Long RECORD_ID = 55L;

    private PayRecordMapper payRecordMapper;
    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private NoticeService noticeService = mock(NoticeService.class);

    @BeforeEach
    void setUp() {
        payRecordMapper = mock(PayRecordMapper.class);
        orderMapper = mock(OrderMapper.class);
        orderItemMapper = mock(OrderItemMapper.class);

        when(payRecordMapper.selectForUpdate(PAY_NO)).thenReturn(record());
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order());
        when(orderMapper.transitStatus(anyLong(), any(Integer.class), any(Integer.class), any(), any()))
                .thenReturn(1);
        when(payRecordMapper.markSuccess(anyLong(), any(), anyString())).thenReturn(1);
        when(orderItemMapper.selectList(any())).thenReturn(List.of());
    }

    @Test
    void confirmBindsAccountResolvedByChannel() {
        PaymentService service = service(new PayAccountResolver() {
            @Override
            public Binding resolve(String channelCode) {
                return "alipay".equals(channelCode) ? new Binding(7L, "支付宝企业号") : null;
            }
        }, true);

        Map<String, Object> result = service.confirmByUser(USER_ID, PAY_NO, "{}");

        assertEquals(PayRecordStatus.SUCCESS.getCode(), result.get("status"));
        verify(payRecordMapper).bindAccount(RECORD_ID, 7L, "支付宝企业号");
    }

    @Test
    void confirmSkipsBindWhenChannelNotBound() {
        PaymentService service = service(channelCode -> null, true);

        service.confirmByUser(USER_ID, PAY_NO, "{}");

        verify(payRecordMapper, never()).bindAccount(anyLong(), any(), anyString());
    }

    @Test
    void confirmStillSucceedsWhenResolverThrows() {
        PaymentService service = service(channelCode -> {
            throw new IllegalStateException("账户表不可用");
        }, true);

        Map<String, Object> result = service.confirmByUser(USER_ID, PAY_NO, "{}");

        // 归户失败不能影响「钱已经收了」这个事实
        assertEquals(PayRecordStatus.SUCCESS.getCode(), result.get("status"));
        verify(payRecordMapper, never()).bindAccount(anyLong(), any(), anyString());
        verify(payRecordMapper).markSuccess(anyLong(), any(), anyString());
    }

    @Test
    void confirmSkipsBindWhenResolverAbsent() {
        PaymentService service = service(null, false);

        Map<String, Object> result = service.confirmByUser(USER_ID, PAY_NO, "{}");

        assertEquals(PayRecordStatus.SUCCESS.getCode(), result.get("status"));
        verify(payRecordMapper, never()).bindAccount(anyLong(), any(), anyString());
    }

    // ---------- 造数 ----------

    private PaymentService service(PayAccountResolver resolver, boolean providerPresent) {
        @SuppressWarnings("unchecked")
        ObjectProvider<PayAccountResolver> provider = mock(ObjectProvider.class);
        if (providerPresent) {
            when(provider.getIfAvailable()).thenReturn(resolver);
        }
        return new PaymentService(payRecordMapper, orderMapper, orderItemMapper, mock(SkuMapper.class),
                mock(com.yichen.mall.product.mapper.SpuMapper.class),
                mock(com.yichen.mall.product.service.StockLogService.class),
                mock(com.yichen.mall.trade.service.PointService.class),
                new NotifyReplayGuard(null), List.of(new com.yichen.mall.payment.channel.MockPaymentChannel(
                        mock(com.yichen.mall.payment.config.MockPaymentProperties.class))), provider,
                noticeService);
    }

    private static PayRecord record() {
        PayRecord record = new PayRecord();
        record.setId(RECORD_ID);
        record.setPayNo(PAY_NO);
        record.setOrderId(ORDER_ID);
        record.setOrderNo("O202612291200000009");
        record.setUserId(USER_ID);
        record.setChannel("alipay");
        record.setAmount(new BigDecimal("99.00"));
        record.setStatus(PayRecordStatus.PENDING.getCode());
        return record;
    }

    private static Order order() {
        Order order = new Order();
        order.setId(ORDER_ID);
        order.setOrderNo("O202612291200000009");
        order.setStatus(OrderStatus.UNPAID.getCode());
        order.setPayAmount(new BigDecimal("99.00"));
        return order;
    }
}
