package com.yichen.mall.framework.notice;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 通知文案（M93）：五个事件的标题正文、分类归属、截断与游客兜底。
 *
 * <p>这一层是纯函数，不碰库：改文案不该让任何测试变红以外的行为变化，
 * 但「标题超 64 字截断」「游客不发」这类边界必须钉住——库里列宽是有上限的。
 */
class NoticeTemplatesTest {

    @Test
    void paidCarriesOrderNoAndAmountWithTwoDecimals() {
        NoticeMessage message = NoticeTemplates.paid(12L, 5L, "YC001", new BigDecimal("99.5"));

        assertEquals(NoticeTypes.ORDER_PAID, message.type());
        assertEquals(NoticeTypes.CATEGORY_TRADE, message.category());
        assertEquals(12L, message.memberId());
        assertEquals("支付成功", message.title());
        assertTrue(message.content().contains("YC001"), message.content());
        assertTrue(message.content().contains("99.50"), message.content());
        assertEquals("order", message.bizType());
        assertEquals(5L, message.bizId());
        assertEquals("YC001", message.bizNo());
    }

    @Test
    void shippedFallsBackToDashForBlankCarrierAndTrackingNo() {
        NoticeMessage message = NoticeTemplates.shipped(12L, 5L, "YC001", " ", null, 3);

        assertEquals("已发货", message.title());
        assertTrue(message.content().contains("「-」"), message.content());
        assertTrue(message.content().contains("共 3 件"), message.content());
        assertEquals(NoticeTypes.CATEGORY_TRADE, message.category());
    }

    @Test
    void waitReturnGoesToAftersaleAndKeepsNonNegativeDays() {
        NoticeMessage message = NoticeTemplates.waitReturn(12L, 8L, "RF001", -5);

        assertEquals(NoticeTypes.CATEGORY_AFTERSALE, message.category());
        assertEquals("退货申请已通过", message.title());
        assertTrue(message.content().contains("0 天内寄回"), message.content());
        assertEquals("refund", message.bizType());
        assertEquals("RF001", message.bizNo());
    }

    @Test
    void refundDoneAndExchangeReshippedBelongToAftersale() {
        NoticeMessage refund = NoticeTemplates.refundDone(12L, 8L, "RF001", "YC001",
                new BigDecimal("0.1"));
        NoticeMessage exchange = NoticeTemplates.exchangeReshipped(12L, 9L, "RF002", "顺丰", "SF123456");

        assertEquals(NoticeTypes.CATEGORY_AFTERSALE, refund.category());
        assertEquals("退款已到账", refund.title());
        assertTrue(refund.content().contains("0.10"), refund.content());
        assertEquals(NoticeTypes.CATEGORY_AFTERSALE, exchange.category());
        assertEquals("换货已补发", exchange.title());
        assertTrue(exchange.content().contains("SF123456"), exchange.content());
    }

    @Test
    void longTextIsClippedByCodePointWithEllipsis() {
        String longOrderNo = "X".repeat(300);
        NoticeMessage message = NoticeTemplates.paid(12L, 5L, longOrderNo, BigDecimal.ONE);

        assertEquals(NoticeTemplates.CONTENT_MAX, message.content().length());
        assertTrue(message.content().endsWith("…"), message.content());
        assertEquals(NoticeTemplates.TITLE_MAX, NoticeTemplates.clip("标".repeat(100),
                NoticeTemplates.TITLE_MAX).length());
        assertTrue(NoticeTemplates.clip("标".repeat(100), 10).endsWith("…"));
        assertEquals("", NoticeTemplates.clip(null, 10));
    }

    @Test
    void guestAndAnonymousOrdersGetNoRecipient() {
        NoticeMessage guest = NoticeTemplates.paid(-123L, 5L, "YC001", BigDecimal.ONE);
        NoticeMessage anonymous = NoticeTemplates.paid(null, 5L, "YC001", BigDecimal.ONE);

        assertNull(guest.memberId());
        assertNull(anonymous.memberId());
    }

    @Test
    void memberIdOfKeepsPositiveIdsOnly() {
        assertEquals(9L, NoticeMessage.memberIdOf(9L));
        assertNull(NoticeMessage.memberIdOf(-1L));
        assertNull(NoticeMessage.memberIdOf(0L));
        assertNull(NoticeMessage.memberIdOf(null));
    }

    @Test
    void typeNameAndKnownAreSingleSource() {
        assertEquals("支付成功", NoticeTypes.nameOf(NoticeTypes.ORDER_PAID));
        assertEquals("未知", NoticeTypes.nameOf("NOPE"));
        assertEquals("未知", NoticeTypes.nameOf(null));
        assertTrue(NoticeTypes.known(" order_paid "));
        assertFalse(NoticeTypes.known("NOPE"));
        assertEquals(NoticeTypes.CATEGORY_TRADE, NoticeTypes.categoryOf("NOPE"));
    }

    @Test
    void consultRepliedGoesToMemberCategoryAndClipsReplyDigest() {
        NoticeMessage message = NoticeTemplates.consultReplied(12L, 123L, "纯棉短袖", "字".repeat(80));

        assertEquals(NoticeTypes.CONSULT_REPLIED, message.type());
        assertEquals(NoticeTypes.CATEGORY_MEMBER, message.category());
        assertEquals("商品咨询已回复", message.title());
        assertEquals("consult", message.bizType());
        assertEquals(123L, message.bizId());
        assertEquals("C000123", message.bizNo());
        assertTrue(message.content().contains("纯棉短袖"), message.content());
        // 回复摘要按 60 码点收，正文整体仍受 255 兜底，不能把一条长回复整段塞进消息
        assertTrue(message.content().contains("…"), message.content());
        assertTrue(message.content().codePointCount(0, message.content().length()) <= NoticeTemplates.CONTENT_MAX);
        assertEquals("商品咨询已回复", NoticeTypes.nameOf(NoticeTypes.CONSULT_REPLIED));
        assertEquals(NoticeTypes.CATEGORY_MEMBER, NoticeTypes.categoryOf(NoticeTypes.CONSULT_REPLIED));
    }

    @Test
    void consultRepliedFallsBackForGuestAndBlankSpuName() {
        assertNull(NoticeTemplates.consultReplied(-1L, 7L, " ", "回复").memberId());

        NoticeMessage message = NoticeTemplates.consultReplied(12L, 7L, null, "建议 M 码");
        assertTrue(message.content().contains("「-」"), message.content());
        assertEquals("C000007", message.bizNo());
    }
}
