package com.yichen.mall.payment.channel;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模拟渠道账单单测（M54）：默认全对、三种注入的确定性、注入标记解析。
 */
class MockReconChannelTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 23);

    private final MockReconChannel channel = new MockReconChannel();

    private static List<ReconChannel.LocalBill> local() {
        return List.of(
                new ReconChannel.LocalBill("PAY1", "Y1", new BigDecimal("329.00"),
                        LocalDateTime.of(2026, 12, 23, 10, 0)),
                new ReconChannel.LocalBill("PAY2", "Y2", new BigDecimal("99.50"),
                        LocalDateTime.of(2026, 12, 23, 11, 30)));
    }

    private List<ReconChannel.BillLine> billOf(Set<String> inject) {
        return channel.billOf(new ReconChannel.BillQuery(MockReconChannel.CODE, DAY, inject), local());
    }

    @Test
    void supportsOnlyMockChannel() {
        assertTrue(channel.supports("mock"));
        assertTrue(channel.supports("MOCK"));
        assertFalse(channel.supports("wechat"));
        assertEquals("mock", channel.code());
    }

    @Test
    void defaultBillMatchesLocalOneToOne() {
        List<ReconChannel.BillLine> lines = billOf(Set.of());

        assertEquals(2, lines.size());
        assertEquals("PAY1", lines.get(0).outTradeNo());
        assertEquals("MOCKPAY1", lines.get(0).channelTradeNo());
        assertEquals(0, new BigDecimal("329.00").compareTo(lines.get(0).amount()));
        assertEquals("PAY2", lines.get(1).outTradeNo());
    }

    @Test
    void emptyLocalGivesEmptyBill() {
        List<ReconChannel.BillLine> lines = channel.billOf(
                new ReconChannel.BillQuery(MockReconChannel.CODE, DAY, Set.of()), List.of());

        assertTrue(lines.isEmpty());
    }

    @Test
    void amountMismatchAddsOneCentOnFirstLine() {
        List<ReconChannel.BillLine> lines = billOf(Set.of(MockReconChannel.INJECT_AMOUNT_MISMATCH));

        assertEquals(2, lines.size());
        assertEquals(0, new BigDecimal("329.01").compareTo(lines.get(0).amount()));
        assertEquals(0, new BigDecimal("99.50").compareTo(lines.get(1).amount()));
    }

    @Test
    void localOnlyDropsLastLine() {
        List<ReconChannel.BillLine> lines = billOf(Set.of(MockReconChannel.INJECT_LOCAL_ONLY));

        assertEquals(1, lines.size());
        assertEquals("PAY1", lines.get(0).outTradeNo());
    }

    @Test
    void channelOnlyAppendsPhantomLine() {
        List<ReconChannel.BillLine> lines = billOf(Set.of(MockReconChannel.INJECT_CHANNEL_ONLY));

        assertEquals(3, lines.size());
        ReconChannel.BillLine phantom = lines.get(2);
        assertEquals("MOCKX20261223", phantom.outTradeNo());
        assertEquals(0, new BigDecimal("0.01").compareTo(phantom.amount()));
        assertEquals(DAY.atTime(23, 59, 58), phantom.paidAt());
    }

    @Test
    void allThreeInjectionsTogetherAreDeterministic() {
        Set<String> inject = Set.of(MockReconChannel.INJECT_CHANNEL_ONLY,
                MockReconChannel.INJECT_LOCAL_ONLY, MockReconChannel.INJECT_AMOUNT_MISMATCH);

        List<ReconChannel.BillLine> lines = billOf(inject);

        assertEquals(2, lines.size());
        assertEquals(0, new BigDecimal("329.01").compareTo(lines.get(0).amount()));
        assertEquals("MOCKX20261223", lines.get(1).outTradeNo());
        assertEquals(lines.size(), billOf(inject).size());
    }

    @Test
    void parseInjectKeepsKnownTokensOnly() {
        assertEquals(Set.of(), MockReconChannel.parseInject(null));
        assertEquals(Set.of(), MockReconChannel.parseInject("  "));
        assertEquals(Set.of(MockReconChannel.INJECT_CHANNEL_ONLY),
                MockReconChannel.parseInject(" channelOnly , unknown "));
        assertEquals(Set.of(MockReconChannel.INJECT_LOCAL_ONLY, MockReconChannel.INJECT_AMOUNT_MISMATCH),
                MockReconChannel.parseInject("localOnly,amountMismatch"));
    }

    @Test
    void hasInjectionReflectsTokens() {
        assertFalse(MockReconChannel.hasInjection(Set.of()));
        assertTrue(MockReconChannel.hasInjection(Set.of(MockReconChannel.INJECT_LOCAL_ONLY)));
        assertFalse(MockReconChannel.hasInjection(null));
    }
}
