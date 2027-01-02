package com.yichen.mall.framework.notice.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.framework.notice.NoticeMessage;
import com.yichen.mall.framework.notice.NoticeTypes;
import com.yichen.mall.framework.notice.dto.NoticeViews;
import com.yichen.mall.framework.notice.entity.Notice;
import com.yichen.mall.framework.notice.mapper.NoticeMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 站内通知读写（M93）：开关与游客兜底、异常不外抛、分页条件、标记已读幂等。
 *
 * <p>publish 的三个失败姿势（开关关、无收件人、写库抛异常）都要「什么都不发生且不抛」——
 * 它是业务旁路，任何一条漏出去都会让发货或退款回滚。
 */
class NoticeServiceTest {

    private NoticeMapper noticeMapper;

    private NoticeService service;

    @BeforeEach
    void setUp() {
        initTableInfo(Notice.class);
        noticeMapper = mock(NoticeMapper.class);
        service = new NoticeService(noticeMapper, true);
    }

    @Test
    void publishWritesOneRowWithAllFields() {
        LocalDateTime before = LocalDateTime.now();
        service.publish(new NoticeMessage(7L, NoticeTypes.CATEGORY_TRADE,
                NoticeTypes.ORDER_PAID, "支付成功", "正文", "order", 3L, "YC001"));

        ArgumentCaptor<Notice> captor = ArgumentCaptor.forClass(Notice.class);
        verify(noticeMapper).insert(captor.capture());
        Notice row = captor.getValue();
        assertEquals(7L, row.getMemberId());
        assertEquals(NoticeTypes.CATEGORY_TRADE, row.getCategory());
        assertEquals(NoticeTypes.ORDER_PAID, row.getType());
        assertEquals("支付成功", row.getTitle());
        assertEquals("正文", row.getContent());
        assertEquals("order", row.getBizType());
        assertEquals(3L, row.getBizId());
        assertEquals("YC001", row.getBizNo());
        assertNull(row.getReadAt());
        assertFalse(row.getCreatedAt().isBefore(before));
    }

    @Test
    void publishSkipsWhenDisabledOrNoRecipient() {
        new NoticeService(noticeMapper, false).publish(new NoticeMessage(
                7L, NoticeTypes.CATEGORY_TRADE, NoticeTypes.ORDER_PAID, "t", "c", "order", 1L, "YC001"));
        service.publish(new NoticeMessage(
                null, NoticeTypes.CATEGORY_TRADE, NoticeTypes.ORDER_PAID, "t", "c", "order", 1L, "YC001"));
        service.publish(null);

        verify(noticeMapper, never()).insert(any(Notice.class));
    }

    @Test
    void publishSwallowsStoreFailure() {
        when(noticeMapper.insert(any(Notice.class))).thenThrow(new IllegalStateException("库挂了"));

        service.publish(new NoticeMessage(7L, NoticeTypes.CATEGORY_TRADE,
                NoticeTypes.ORDER_PAID, "t", "c", "order", 1L, "YC001"));
    }

    @Test
    void unreadCountsSumThreeCategories() {
        when(noticeMapper.selectCount(any())).thenReturn(2L, 3L, 4L);

        NoticeViews.UnreadCounts counts = service.unreadCounts(7L);

        assertEquals(9L, counts.total());
        assertEquals(2L, counts.trade());
        assertEquals(3L, counts.aftersale());
        assertEquals(4L, counts.member());
    }

    @Test
    void unreadCountsForAnonymousMemberIsZero() {
        NoticeViews.UnreadCounts counts = service.unreadCounts(null);

        assertEquals(0L, counts.total());
        verify(noticeMapper, never()).selectCount(any());
    }

    @Test
    void pageFiltersUnreadAndCapsPageSize() {
        Notice row = new Notice();
        row.setId(1L);
        row.setType(NoticeTypes.ORDER_SHIPPED);
        row.setCategory(NoticeTypes.CATEGORY_TRADE);
        row.setTitle("已发货");
        row.setCreatedAt(LocalDateTime.now());
        doReturn(pageOf(row)).when(noticeMapper).selectPage(any(), any());

        PageResult<NoticeViews.Item> result = service.pageForMember(7L, null, true, 0, 999);

        assertEquals(1L, result.getTotal());
        assertEquals("已发货", result.getRecords().get(0).title());
        assertEquals("已发货", result.getRecords().get(0).typeName());
        assertFalse(result.getRecords().get(0).read());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Page<Notice>> pageCaptor = ArgumentCaptor.forClass(Page.class);
        verify(noticeMapper).selectPage(pageCaptor.capture(), any());
        assertEquals(1L, pageCaptor.getValue().getCurrent());
        assertEquals(100L, pageCaptor.getValue().getSize());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<Notice>> wrapperCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(noticeMapper).selectPage(any(), wrapperCaptor.capture());
        String sql = wrapperCaptor.getValue().getSqlSegment().toLowerCase();
        assertTrue(sql.contains("read_at is null"), sql);
        assertTrue(sql.contains("order by"), sql);
    }

    @Test
    void pageIgnoresUnknownCategory() {
        doReturn(pageOf(null, 0L)).when(noticeMapper).selectPage(any(), any());

        service.pageForMember(7L, 99, false, 2, 10);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<Notice>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(noticeMapper).selectPage(any(), captor.capture());
        String sql = captor.getValue().getSqlSegment().toLowerCase();
        assertFalse(sql.contains("category"), sql);
    }

    @Test
    void markReadIsIdempotentForOwnRow() {
        when(noticeMapper.markRead(eq(1L), eq(7L), any())).thenReturn(1, 0);
        Notice existing = new Notice();
        existing.setId(1L);
        existing.setReadAt(LocalDateTime.now());
        when(noticeMapper.selectOne(any())).thenReturn(existing);

        assertTrue(service.markRead(7L, 1L));
        assertTrue(service.markRead(7L, 1L));
    }

    @Test
    void markReadRejectsForeignOrMissingRow() {
        when(noticeMapper.markRead(eq(1L), eq(7L), any())).thenReturn(0);
        when(noticeMapper.selectOne(any())).thenReturn(null);

        assertFalse(service.markRead(7L, 1L));
        assertFalse(service.markRead(null, 1L));
    }

    @Test
    void markAllReadReturnsUpdatedRows() {
        when(noticeMapper.markAllRead(eq(7L), any())).thenReturn(3);

        assertEquals(3L, service.markAllRead(7L));
        assertEquals(0L, service.markAllRead(null));
    }

    private static Page<Notice> pageOf(Notice row) {
        return pageOf(row, 1L);
    }

    private static Page<Notice> pageOf(Notice row, long total) {
        Page<Notice> page = new Page<>(1, 20);
        page.setRecords(row == null ? List.of() : List.of(row));
        page.setTotal(total);
        return page;
    }

    private static void initTableInfo(Class<?> entity) {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), entity);
    }
}
