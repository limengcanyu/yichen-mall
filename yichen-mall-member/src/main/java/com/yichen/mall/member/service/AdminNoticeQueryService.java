package com.yichen.mall.member.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.framework.notice.NoticeTypes;
import com.yichen.mall.framework.notice.dto.NoticeViews;
import com.yichen.mall.framework.notice.entity.Notice;
import com.yichen.mall.framework.notice.mapper.NoticeMapper;
import com.yichen.mall.member.entity.Member;
import com.yichen.mall.member.mapper.MemberMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 管理端站内通知只读台账（M93）。
 *
 * <p>放在 member 模块而不是 framework：台账要把 {@code member_id} 翻成手机号 / 昵称，
 * 而 {@code ums_member} 归会员模块，framework 不该反向依赖它。管理端只读、没有任何写入口——
 * 发送只发生在业务状态流转处，管理端不提供「补发 / 群发 / 删除」。
 */
@Service
public class AdminNoticeQueryService {

    private static final Set<Integer> DAY_OPTIONS = Set.of(1, 7, 30, 90);

    private static final int DEFAULT_DAYS = 7;

    private static final long MAX_PAGE_SIZE = 100;

    private static final int KEYWORD_MEMBER_LIMIT = 500;

    private final NoticeMapper noticeMapper;

    private final MemberMapper memberMapper;

    public AdminNoticeQueryService(NoticeMapper noticeMapper, MemberMapper memberMapper) {
        this.noticeMapper = noticeMapper;
        this.memberMapper = memberMapper;
    }

    /** 台账分页：按时间倒序，多带收件会员资料（一次 {@code IN} 装配，不逐行查）。 */
    public PageResult<NoticeViews.AdminItem> page(NoticeViews.Query query) {
        LambdaQueryWrapper<Notice> wrapper = wrapperOf(query);
        if (wrapper == null) {
            return PageResult.empty();
        }
        wrapper.orderByDesc(Notice::getCreatedAt).orderByDesc(Notice::getId);
        Page<Notice> page = noticeMapper.selectPage(
                new Page<>(normalizePageNo(query.pageNo()), normalizePageSize(query.pageSize())), wrapper);
        Map<Long, Member> members = membersOf(page.getRecords().stream()
                .map(Notice::getMemberId).filter(Objects::nonNull).distinct().toList());
        List<NoticeViews.AdminItem> records = page.getRecords().stream()
                .map(row -> toAdminItem(row, members.get(row.getMemberId())))
                .toList();
        return PageResult.of(page.getTotal(), records);
    }

    /** 概览：窗口内总数 / 未读 / 已读率（一位小数）/ 收件人数。 */
    public NoticeViews.AdminSummary summary(int days) {
        int span = daysOf(days);
        LocalDateTime from = LocalDateTime.now().minusDays(span);
        long total = count(new LambdaQueryWrapper<Notice>().ge(Notice::getCreatedAt, from));
        long unread = count(new LambdaQueryWrapper<Notice>()
                .ge(Notice::getCreatedAt, from)
                .isNull(Notice::getReadAt));
        List<Notice> rows = noticeMapper.selectList(new LambdaQueryWrapper<Notice>()
                .select(Notice::getMemberId)
                .ge(Notice::getCreatedAt, from));
        long members = rows.stream().map(Notice::getMemberId).filter(Objects::nonNull)
                .distinct().count();
        return new NoticeViews.AdminSummary(span, total, unread, readRate(total, unread), members);
    }

    private long count(LambdaQueryWrapper<Notice> wrapper) {
        Long value = noticeMapper.selectCount(wrapper);
        return value == null ? 0 : value;
    }

    /** 已读率 = 已读 / 总数，一位小数百分比；总数 0 时给 0.0 而不是 null（页面要显示数字）。 */
    private String readRate(long total, long unread) {
        if (total <= 0) {
            return "0.0";
        }
        long read = total - unread;
        return BigDecimal.valueOf(read * 100L)
                .divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP)
                .toPlainString();
    }

    /**
     * 条件装配；返回 null 表示「关键字筛不出任何会员」，调用方直接给空页
     * （不能退化成不加条件，否则客服搜一个不存在的手机号会看到全店消息）。
     */
    private LambdaQueryWrapper<Notice> wrapperOf(NoticeViews.Query query) {
        LambdaQueryWrapper<Notice> wrapper = new LambdaQueryWrapper<>();
        wrapper.ge(Notice::getCreatedAt, LocalDateTime.now().minusDays(daysOf(query.days())));
        if (query.memberId() != null) {
            wrapper.eq(Notice::getMemberId, query.memberId());
        }
        String keyword = query.memberKeyword() == null ? null : query.memberKeyword().trim();
        if (keyword != null && !keyword.isEmpty()) {
            List<Long> ids = memberIdsOf(keyword);
            if (ids.isEmpty()) {
                return null;
            }
            wrapper.in(Notice::getMemberId, ids);
        }
        String type = query.type() == null ? null : query.type().trim().toUpperCase();
        if (NoticeTypes.known(type)) {
            wrapper.eq(Notice::getType, type);
        }
        String bizNo = query.bizNo() == null ? null : query.bizNo().trim();
        if (bizNo != null && !bizNo.isEmpty()) {
            wrapper.eq(Notice::getBizNo, bizNo);
        }
        if (query.read() != null && query.read() == 1) {
            wrapper.isNotNull(Notice::getReadAt);
        } else if (query.read() != null && query.read() == 0) {
            wrapper.isNull(Notice::getReadAt);
        }
        return wrapper;
    }

    private List<Long> memberIdsOf(String keyword) {
        String like = keyword.length() > 32 ? keyword.substring(0, 32) : keyword;
        List<Member> members = memberMapper.selectList(new LambdaQueryWrapper<Member>()
                .select(Member::getId)
                .and(w -> w.like(Member::getPhone, like).or().like(Member::getNickname, like))
                .last("LIMIT " + KEYWORD_MEMBER_LIMIT));
        return members.stream().map(Member::getId).toList();
    }

    private Map<Long, Member> membersOf(List<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, Member> map = new HashMap<>();
        for (Member member : memberMapper.selectList(new LambdaQueryWrapper<Member>()
                .select(Member::getId, Member::getPhone, Member::getNickname)
                .in(Member::getId, ids))) {
            map.put(member.getId(), member);
        }
        return map;
    }

    private NoticeViews.AdminItem toAdminItem(Notice row, Member member) {
        return new NoticeViews.AdminItem(row.getId(), row.getMemberId(),
                member == null ? null : member.getNickname(),
                member == null ? null : member.getPhone(),
                row.getCategory() == null ? 0 : row.getCategory(), row.getType(),
                NoticeTypes.nameOf(row.getType()), row.getTitle(), row.getContent(), row.getBizType(),
                row.getBizNo(), row.getReadAt() != null, row.getReadAt(), row.getCreatedAt());
    }

    private static int daysOf(int days) {
        return DAY_OPTIONS.contains(days) ? days : DEFAULT_DAYS;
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
