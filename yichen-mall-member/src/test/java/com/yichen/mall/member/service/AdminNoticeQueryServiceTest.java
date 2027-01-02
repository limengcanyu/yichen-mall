package com.yichen.mall.member.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.framework.notice.NoticeTypes;
import com.yichen.mall.framework.notice.dto.NoticeViews;
import com.yichen.mall.framework.notice.entity.Notice;
import com.yichen.mall.framework.notice.mapper.NoticeMapper;
import com.yichen.mall.member.entity.Member;
import com.yichen.mall.member.mapper.MemberMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 管理端通知台账（M93）：关键字查不到会员给空页、窗口归一、已读率一位小数、会员资料装配。
 *
 * <p>「关键字搜不到 → 空页」是安全口径：退化成不加条件会让客服搜一个不存在的手机号
 * 看到全店所有会员的消息。
 */
@ExtendWith(MockitoExtension.class)
class AdminNoticeQueryServiceTest {

    @Mock
    private NoticeMapper noticeMapper;

    @Mock
    private MemberMapper memberMapper;

    @BeforeAll
    static void initTableMeta() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Notice.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Member.class);
    }

    private AdminNoticeQueryService service() {
        return new AdminNoticeQueryService(noticeMapper, memberMapper);
    }

    @Test
    void unknownMemberKeywordReturnsEmptyPageWithoutTouchingNotices() {
        when(memberMapper.selectList(any())).thenReturn(List.of());

        PageResult<NoticeViews.AdminItem> result = service().page(query(null, "13900000000", null, null, null, 7, 1, 20));

        assertEquals(0L, result.getTotal());
        assertTrue(result.getRecords().isEmpty());
        verify(noticeMapper, never()).selectPage(any(), any());
    }

    @Test
    void knownKeywordNarrowsByMemberIds() {
        Member member = member(7L, "13900008888", "小易");
        when(memberMapper.selectList(any())).thenReturn(List.of(member), List.of(member));
        doReturn(pageOf(notice(7L, NoticeTypes.ORDER_SHIPPED))).when(noticeMapper).selectPage(any(), any());

        PageResult<NoticeViews.AdminItem> result = service().page(query(null, " 1390000 ", null, null, null, 7, 1, 20));

        assertEquals(1L, result.getTotal());
        assertEquals("小易", result.getRecords().get(0).memberName());
        assertEquals("13900008888", result.getRecords().get(0).memberPhone());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<Notice>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(noticeMapper).selectPage(any(), captor.capture());
        String sql = captor.getValue().getSqlSegment().toLowerCase();
        assertTrue(sql.contains("member_id in"), sql);
    }

    @Test
    void unknownTypeAndBlankBizNoAreNotFiltered() {
        doReturn(pageOf(notice(7L, NoticeTypes.ORDER_PAID))).when(noticeMapper).selectPage(any(), any());

        service().page(query(0L, " ", "NOPE", "  ", null, 7, 1, 20));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<Notice>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(noticeMapper).selectPage(any(), captor.capture());
        String sql = captor.getValue().getSqlSegment().toLowerCase();
        assertFalse(sql.contains("biz_no"), sql);
        assertFalse(sql.contains("type"), sql);
        assertTrue(sql.contains("member_id"), sql);
    }

    @Test
    void readFlagMapsToNullChecksOnReadAt() {
        doReturn(pageOf(null)).when(noticeMapper).selectPage(any(), any());

        service().page(query(null, null, null, null, 1, 7, 1, 20));
        service().page(query(null, null, null, null, 0, 7, 1, 20));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<Notice>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(noticeMapper, org.mockito.Mockito.times(2)).selectPage(any(), captor.capture());
        String read = captor.getAllValues().get(0).getSqlSegment().toLowerCase();
        String unread = captor.getAllValues().get(1).getSqlSegment().toLowerCase();
        assertTrue(read.contains("read_at is not null"), read);
        assertTrue(unread.contains("read_at is null"), unread);
    }

    @Test
    void pagingIsNormalizedAndCapped() {
        doReturn(pageOf(null)).when(noticeMapper).selectPage(any(), any());

        service().page(query(null, null, null, null, null, 7, 0, 999));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Page<Notice>> captor = ArgumentCaptor.forClass(Page.class);
        verify(noticeMapper).selectPage(captor.capture(), any());
        assertEquals(1L, captor.getValue().getCurrent());
        assertEquals(100L, captor.getValue().getSize());
    }

    @Test
    void missingMemberStillRendersRow() {
        when(memberMapper.selectList(any())).thenReturn(List.of());
        doReturn(pageOf(notice(7L, NoticeTypes.REFUND_DONE))).when(noticeMapper).selectPage(any(), any());

        NoticeViews.AdminItem item = service().page(query(null, null, null, null, null, 7, 1, 20))
                .getRecords().get(0);

        assertEquals(7L, item.memberId());
        assertNull(item.memberName());
        assertNull(item.memberPhone());
        assertEquals("退款已到账", item.typeName());
    }

    @Test
    void summaryGivesZeroRateAndNormalizedWindow() {
        when(noticeMapper.selectCount(any())).thenReturn(0L, 0L);
        when(noticeMapper.selectList(any())).thenReturn(List.of());

        NoticeViews.AdminSummary summary = service().summary(5);

        assertEquals(7, summary.days());
        assertEquals(0L, summary.total());
        assertEquals(0L, summary.unread());
        assertEquals("0.0", summary.readRate());
        assertEquals(0L, summary.members());
    }

    @Test
    void summaryKeepsOneDecimalAndCountsDistinctMembers() {
        when(noticeMapper.selectCount(any())).thenReturn(4L, 1L);
        when(noticeMapper.selectList(any())).thenReturn(List.of(notice(7L, NoticeTypes.ORDER_PAID),
                notice(7L, NoticeTypes.ORDER_PAID), notice(8L, NoticeTypes.ORDER_PAID)));

        NoticeViews.AdminSummary summary = service().summary(90);

        assertEquals(90, summary.days());
        assertEquals(4L, summary.total());
        assertEquals(1L, summary.unread());
        assertEquals("75.0", summary.readRate());
        assertEquals(2L, summary.members());
    }

    private static NoticeViews.Query query(Long memberId, String keyword, String type, String bizNo,
                                           Integer read, int days, long pageNo, long pageSize) {
        return new NoticeViews.Query(memberId, keyword, type, bizNo, read, days, pageNo, pageSize);
    }

    private static Member member(Long id, String phone, String nickname) {
        Member member = new Member();
        member.setId(id);
        member.setPhone(phone);
        member.setNickname(nickname);
        return member;
    }

    private static Notice notice(Long memberId, String type) {
        Notice row = new Notice();
        row.setId(1L);
        row.setMemberId(memberId);
        row.setType(type);
        row.setCategory(NoticeTypes.categoryOf(type));
        row.setTitle(NoticeTypes.nameOf(type));
        row.setCreatedAt(LocalDateTime.now());
        return row;
    }

    private static Page<Notice> pageOf(Notice row) {
        Page<Notice> page = new Page<>(1, 20);
        page.setRecords(row == null ? List.of() : List.of(row));
        page.setTotal(row == null ? 0L : 1L);
        return page;
    }
}
