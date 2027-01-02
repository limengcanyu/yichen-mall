package com.yichen.mall.framework.notice.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.framework.notice.NoticeMessage;
import com.yichen.mall.framework.notice.NoticeTypes;
import com.yichen.mall.framework.notice.dto.NoticeViews;
import com.yichen.mall.framework.notice.entity.Notice;
import com.yichen.mall.framework.notice.mapper.NoticeMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 站内通知的读写（M93）：写是旁路，读是买家消息页的三个接口。
 *
 * <p>三个刻意的选择与 M89 审计一致：
 * <ul>
 *   <li>**旁路不改业务**：{@link #publish} 内部把异常吞成 warn——消息丢一条是瑕疵，
 *       发货/退款被消息拖挂不行。</li>
 *   <li>**独立事务**：业务事务已提交后才发信，但自己也要一个事务边界，避免出现
 *       「消息插了一半跟着别人回滚」或半开事务。</li>
 *   <li>**同步写**：{@code TenantContext} 是 ThreadLocal，异步线程会写成 {@code tenant_id=0} 的错行。</li>
 * </ul>
 *
 * <p>幂等不在这一层做：同一个事件重复发的唯一来源是「业务状态被重复推进」，而状态流转
 * 全部是条件 UPDATE（{@code markSuccess} / {@code shipOrder} / {@code transitStatus}），
 * 0 行时调用方就不会走到这里。
 */
@Service
public class NoticeService {

    private static final Logger log = LoggerFactory.getLogger(NoticeService.class);

    private static final long MAX_PAGE_SIZE = 100;

    private final NoticeMapper noticeMapper;

    private final boolean enabled;

    public NoticeService(NoticeMapper noticeMapper,
                         @Value("${yichen.mall.notice.enabled:true}") boolean enabled) {
        this.noticeMapper = noticeMapper;
        this.enabled = enabled;
    }

    /** 发一条消息；无收件人、开关关闭或写失败都只影响这一条，绝不外抛。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void publish(NoticeMessage message) {
        if (!enabled || message == null || message.memberId() == null) {
            return;
        }
        try {
            Notice row = new Notice();
            row.setMemberId(message.memberId());
            row.setCategory(message.category());
            row.setType(message.type());
            row.setTitle(message.title());
            row.setContent(message.content());
            row.setBizType(message.bizType());
            row.setBizId(message.bizId());
            row.setBizNo(message.bizNo());
            row.setCreatedAt(LocalDateTime.now());
            noticeMapper.insert(row);
        } catch (Exception e) {
            log.warn("站内通知发送失败（不影响业务）：member={} type={} bizNo={} 原因={}",
                    message.memberId(), message.type(), message.bizNo(), e.toString());
        }
    }

    /** 买家消息分页：按创建时间倒序、同一秒按 id 兜底。 */
    public PageResult<NoticeViews.Item> pageForMember(Long memberId, Integer category, Boolean unreadOnly,
                                                      long pageNo, long pageSize) {
        if (memberId == null) {
            return PageResult.empty();
        }
        LambdaQueryWrapper<Notice> wrapper = new LambdaQueryWrapper<Notice>()
                .eq(Notice::getMemberId, memberId)
                .orderByDesc(Notice::getCreatedAt)
                .orderByDesc(Notice::getId);
        if (category != null && category >= NoticeTypes.CATEGORY_TRADE
                && category <= NoticeTypes.CATEGORY_MEMBER) {
            wrapper.eq(Notice::getCategory, category);
        }
        if (Boolean.TRUE.equals(unreadOnly)) {
            wrapper.isNull(Notice::getReadAt);
        }
        Page<Notice> page = noticeMapper.selectPage(new Page<>(normalizePageNo(pageNo),
                normalizePageSize(pageSize)), wrapper);
        List<NoticeViews.Item> records = page.getRecords().stream().map(NoticeViews.Item::of).toList();
        return PageResult.of(page.getTotal(), records);
    }

    /** 四类未读数（合计 / 交易 / 售后 / 会员），四个轻量 count 走同一条索引。 */
    public NoticeViews.UnreadCounts unreadCounts(Long memberId) {
        if (memberId == null) {
            return new NoticeViews.UnreadCounts(0, 0, 0, 0);
        }
        long trade = countUnread(memberId, NoticeTypes.CATEGORY_TRADE);
        long aftersale = countUnread(memberId, NoticeTypes.CATEGORY_AFTERSALE);
        long member = countUnread(memberId, NoticeTypes.CATEGORY_MEMBER);
        return new NoticeViews.UnreadCounts(trade + aftersale + member, trade, aftersale, member);
    }

    /**
     * 标记一条已读。
     *
     * @return 消息属于本人即 true（本来已读也算成功，重复点击不报错）；不存在或不是本人的返回 false
     */
    public boolean markRead(Long memberId, Long noticeId) {
        if (memberId == null || noticeId == null) {
            return false;
        }
        if (noticeMapper.markRead(noticeId, memberId, LocalDateTime.now()) > 0) {
            return true;
        }
        Notice existing = noticeMapper.selectOne(new LambdaQueryWrapper<Notice>()
                .eq(Notice::getId, noticeId)
                .eq(Notice::getMemberId, memberId));
        return existing != null;
    }

    /** 本人全部未读标已读，返回本次实际更新条数。 */
    public long markAllRead(Long memberId) {
        if (memberId == null) {
            return 0;
        }
        return noticeMapper.markAllRead(memberId, LocalDateTime.now());
    }

    private long countUnread(Long memberId, int category) {
        Long count = noticeMapper.selectCount(new LambdaQueryWrapper<Notice>()
                .eq(Notice::getMemberId, memberId)
                .eq(Notice::getCategory, category)
                .isNull(Notice::getReadAt));
        return count == null ? 0 : count;
    }

    private long normalizePageNo(long pageNo) {
        return pageNo < 1 ? 1 : pageNo;
    }

    private long normalizePageSize(long pageSize) {
        if (pageSize < 1) {
            return 20;
        }
        return Math.min(pageSize, MAX_PAGE_SIZE);
    }
}
