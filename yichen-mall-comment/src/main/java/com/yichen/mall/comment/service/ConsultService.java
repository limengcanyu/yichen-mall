package com.yichen.mall.comment.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.comment.dto.ConsultCreateRequest;
import com.yichen.mall.comment.dto.ConsultQuery;
import com.yichen.mall.comment.dto.ConsultViews;
import com.yichen.mall.comment.entity.Consult;
import com.yichen.mall.comment.mapper.ConsultMapper;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.notice.NoticeTemplates;
import com.yichen.mall.framework.notice.service.NoticeService;
import com.yichen.mall.member.entity.Member;
import com.yichen.mall.member.mapper.MemberMapper;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 商品咨询（M94）：买家提问、商家回复、回复后给买家发一条站内通知。
 *
 * <p>不变量：
 * <ul>
 *   <li>只有**会员**能提问：游客没有稳定的收件人，回复发不出去，入口直接不给；</li>
 *   <li>同一会员对同一商品**同时只能有一条待回复**，靠查询判（不建唯一键，回复后再问是正常需求）；</li>
 *   <li>回复只接受 {@code status=0}，内容 / 时间 / 回复人一次写入，**回复后不可修改**；</li>
 *   <li>通知只在 {@code 0 → 1} 那一次发出，幂等分支（已是已回复）不重发。</li>
 * </ul>
 *
 * <p>公开区（详情页「问大家」）**只出已回复**：把没人回答的问题晒在详情页既伤转化也伤信任。
 */
@Service
public class ConsultService {

    private static final Logger log = LoggerFactory.getLogger(ConsultService.class);

    private static final long MINE_PAGE_SIZE = 10L;
    private static final long PUBLIC_PAGE_SIZE = 5L;
    private static final long PUBLIC_PAGE_MAX = 20L;
    private static final long ADMIN_PAGE_SIZE = 10L;

    private static final int QUESTION_MIN = 5;
    private static final int QUESTION_MAX = 500;
    private static final int REPLY_MAX = 1000;
    private static final int KEYWORD_MAX = 32;

    private static final int DEFAULT_LIST_DAYS = 7;
    private static final int DEFAULT_SUMMARY_DAYS = 30;
    /** 区间只认这几个值，其余一律回落到默认——不报错，避免前端误传把页面弄空。 */
    private static final Set<Integer> DAY_OPTIONS = Set.of(1, 7, 30, 90);

    private static final String UNKNOWN_MEMBER = "会员";

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ConsultMapper consultMapper;

    private final SpuMapper spuMapper;

    private final SkuMapper skuMapper;

    private final MemberMapper memberMapper;

    private final NoticeService noticeService;

    public ConsultService(ConsultMapper consultMapper,
                          SpuMapper spuMapper,
                          SkuMapper skuMapper,
                          MemberMapper memberMapper,
                          NoticeService noticeService) {
        this.consultMapper = consultMapper;
        this.spuMapper = spuMapper;
        this.skuMapper = skuMapper;
        this.memberMapper = memberMapper;
        this.noticeService = noticeService;
    }

    // ------------------------------------------------------------------ 买家

    /** 提问：上架校验 → 规格归属 → 频率限制 → 落库。 */
    @Transactional
    public ConsultViews.CreateResult create(Long memberId, ConsultCreateRequest request) {
        if (memberId == null || memberId <= 0) {
            throw new BizException("请登录会员账号后再咨询");
        }
        String question = request.getContent() == null ? "" : request.getContent().trim();
        if (question.length() < QUESTION_MIN) {
            throw new BizException("咨询内容至少 " + QUESTION_MIN + " 个字");
        }
        if (question.length() > QUESTION_MAX) {
            throw new BizException("咨询最多 " + QUESTION_MAX + " 字");
        }
        Spu spu = spuMapper.selectById(request.getSpuId());
        if (spu == null || spu.getStatus() == null || spu.getStatus() != 1) {
            throw new BizException("商品不存在或已下架");
        }
        if (request.getSkuId() != null) {
            Sku sku = skuMapper.selectById(request.getSkuId());
            if (sku == null || !spu.getId().equals(sku.getSpuId())) {
                throw new BizException("规格不属于该商品");
            }
            if (sku.getStatus() == null || sku.getStatus() != 1) {
                throw new BizException("该规格已下架");
            }
        }
        if (consultMapper.countPending(memberId, spu.getId()) > 0) {
            throw new BizException("该商品还有待回复的咨询，请等待商家回复");
        }
        Consult row = new Consult();
        row.setSpuId(spu.getId());
        row.setSkuId(request.getSkuId());
        row.setSpuName(clipName(spu.getName()));
        row.setMemberId(memberId);
        row.setMemberName(nicknameOf(memberId));
        row.setQuestion(question);
        row.setStatus(Consult.STATUS_PENDING);
        row.setCreatedAt(LocalDateTime.now());
        row.setUpdatedAt(row.getCreatedAt());
        consultMapper.insert(row);
        return new ConsultViews.CreateResult(row.getId(), ConsultViews.noOf(row.getId()),
                row.getStatus(), ConsultViews.statusNameOf(row.getStatus()));
    }

    /** 买家「我的咨询」：只按本人 member_id 查，接口层没有看别人咨询的入口。 */
    public PageResult<ConsultViews.MineItem> mine(Long memberId, Integer status, long pageNo, long pageSize) {
        if (memberId == null || memberId <= 0) {
            throw new BizException("请登录会员账号后再查看咨询");
        }
        LambdaQueryWrapper<Consult> wrapper = new LambdaQueryWrapper<Consult>()
                .eq(Consult::getMemberId, memberId)
                .eq(status != null, Consult::getStatus, status)
                .orderByDesc(Consult::getCreatedAt)
                .orderByDesc(Consult::getId);
        Page<Consult> page = consultMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, MINE_PAGE_SIZE)), wrapper);
        List<Long> spuIds = page.getRecords().stream().map(Consult::getSpuId).distinct().toList();
        Map<Long, String> images = mainImagesOf(spuIds);
        List<ConsultViews.MineItem> items = page.getRecords().stream()
                .map(c -> new ConsultViews.MineItem(c.getId(), ConsultViews.noOf(c.getId()), c.getSpuId(),
                        c.getSpuName(), images.get(c.getSpuId()), c.getSkuId(), c.getQuestion(), c.getStatus(),
                        ConsultViews.statusNameOf(c.getStatus()), c.getReplyContent(),
                        ts(c.getRepliedAt()), ts(c.getCreatedAt())))
                .toList();
        return PageResult.of(page.getTotal(), items);
    }

    // ------------------------------------------------------------------ 公开

    /** 商品详情页「问大家」：只出已回复，按回复时间倒序（刚被回答的更该被看到）。 */
    public PageResult<ConsultViews.PublicItem> publicPage(Long spuId, long pageNo, long pageSize) {
        if (spuId == null || spuId <= 0) {
            throw new BizException("商品不存在");
        }
        long size = Math.min(PageQuery.pageSize(pageSize, PUBLIC_PAGE_SIZE), PUBLIC_PAGE_MAX);
        LambdaQueryWrapper<Consult> wrapper = new LambdaQueryWrapper<Consult>()
                .eq(Consult::getSpuId, spuId)
                .eq(Consult::getStatus, Consult.STATUS_REPLIED)
                .orderByDesc(Consult::getRepliedAt)
                .orderByDesc(Consult::getId);
        Page<Consult> page = consultMapper.selectPage(new Page<>(PageQuery.pageNo(pageNo), size), wrapper);
        List<ConsultViews.PublicItem> items = page.getRecords().stream()
                .map(c -> new ConsultViews.PublicItem(c.getMemberName(), c.getQuestion(), c.getReplyContent(),
                        ts(c.getRepliedAt())))
                .toList();
        return PageResult.of(page.getTotal(), items);
    }

    // ------------------------------------------------------------------ 管理端

    /** 管理端台账：状态 / 商品 / 关键词 / 窗口天数，条件之间 AND。 */
    public PageResult<ConsultViews.AdminItem> adminPage(ConsultQuery query, long pageNo, long pageSize) {
        ConsultQuery q = query == null ? new ConsultQuery() : query;
        int days = daysOf(q.getDays(), DEFAULT_LIST_DAYS);
        String keyword = keywordOf(q.getKeyword());
        LambdaQueryWrapper<Consult> wrapper = new LambdaQueryWrapper<Consult>()
                .eq(q.getStatus() != null, Consult::getStatus, q.getStatus())
                .eq(q.getSpuId() != null, Consult::getSpuId, q.getSpuId())
                .ge(Consult::getCreatedAt, LocalDateTime.now().minusDays(days))
                .and(keyword != null, w -> w.like(Consult::getQuestion, keyword)
                        .or().like(Consult::getReplyContent, keyword)
                        .or().like(Consult::getSpuName, keyword))
                .orderByDesc(Consult::getCreatedAt)
                .orderByDesc(Consult::getId);
        Page<Consult> page = consultMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, ADMIN_PAGE_SIZE)), wrapper);
        return PageResult.of(page.getTotal(), toAdminItems(page.getRecords()));
    }

    /** 区间汇总：分母是窗口内全部咨询（含待回复与已关闭），平均回复时长按已回复行现算。 */
    public ConsultViews.Summary summary(Integer days) {
        int window = daysOf(days, DEFAULT_SUMMARY_DAYS);
        Map<String, Object> row = consultMapper.selectSummary(LocalDateTime.now().minusDays(window));
        long total = longOf(row, "total");
        long pending = longOf(row, "pending");
        long replied = longOf(row, "replied");
        long closed = longOf(row, "closed");
        long replyMinutes = longOf(row, "reply_minutes");
        String replyRate = total <= 0 ? "0.0"
                : BigDecimal.valueOf(replied * 100L).divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP)
                        .toPlainString();
        String avgReplyHours = replied <= 0 ? null
                : BigDecimal.valueOf(replyMinutes)
                        .divide(BigDecimal.valueOf(replied * 60L), 1, RoundingMode.HALF_UP).toPlainString();
        return new ConsultViews.Summary(window, total, pending, replied, closed, replyRate, avgReplyHours);
    }

    /**
     * 回复：只接受待回复；0 行时回查现值决定幂等返回还是报错，成功且是首次回复才发通知。
     */
    @Transactional
    public ConsultViews.AdminItem reply(Long id, String content, String operator) {
        String text = content == null ? "" : content.trim();
        if (text.isEmpty()) {
            throw new BizException("回复内容不能为空");
        }
        if (text.length() > REPLY_MAX) {
            throw new BizException("回复最多 " + REPLY_MAX + " 字");
        }
        Consult row = requireConsult(id);
        if (row.getStatus() != null && row.getStatus() == Consult.STATUS_CLOSED) {
            throw new BizException("已关闭的咨询不能再回复");
        }
        LocalDateTime now = LocalDateTime.now();
        String by = operator == null || operator.isBlank() ? "管理员" : operator.trim();
        int rows = consultMapper.reply(id, text, now, by);
        boolean firstReply = rows > 0;
        if (!firstReply) {
            Consult current = consultMapper.selectById(id);
            if (current == null) {
                throw new BizException("咨询不存在");
            }
            if (current.getStatus() != null && current.getStatus() == Consult.STATUS_REPLIED) {
                // 并发下被别人抢先回复：幂等返回当前单，不重复发通知
                return toAdminItem(current, phoneTailOf(List.of(current)).get(current.getMemberId()));
            }
            if (current.getStatus() != null && current.getStatus() == Consult.STATUS_CLOSED) {
                throw new BizException("已关闭的咨询不能再回复");
            }
            throw new BizException("回复失败，请刷新后重试");
        }
        Consult updated = consultMapper.selectById(id);
        if (updated == null) {
            throw new BizException("咨询不存在");
        }
        noticeService.publish(NoticeTemplates.consultReplied(updated.getMemberId(), updated.getId(),
                updated.getSpuName(), text));
        return toAdminItem(updated, phoneTailOf(List.of(updated)).get(updated.getMemberId()));
    }

    /** 关闭：待回复与已回复都可关；已关闭再关幂等返回当前单。 */
    @Transactional
    public ConsultViews.AdminItem close(Long id) {
        Consult row = requireConsult(id);
        if (row.getStatus() != null && row.getStatus() == Consult.STATUS_CLOSED) {
            return toAdminItem(row, phoneTailOf(List.of(row)).get(row.getMemberId()));
        }
        LocalDateTime now = LocalDateTime.now();
        if (consultMapper.close(id, now) == 0) {
            Consult current = consultMapper.selectById(id);
            if (current == null) {
                throw new BizException("咨询不存在");
            }
            if (current.getStatus() != null && current.getStatus() == Consult.STATUS_CLOSED) {
                return toAdminItem(current, phoneTailOf(List.of(current)).get(current.getMemberId()));
            }
            throw new BizException("关闭失败，请刷新后重试");
        }
        Consult updated = consultMapper.selectById(id);
        if (updated == null) {
            throw new BizException("咨询不存在");
        }
        return toAdminItem(updated, phoneTailOf(List.of(updated)).get(updated.getMemberId()));
    }

    /** 待回复总数（看板 / 侧栏徽标）。 */
    public long pendingCount() {
        return consultMapper.countPendingAll();
    }

    // ------------------------------------------------------------------ 内部

    private Consult requireConsult(Long id) {
        if (id == null || id <= 0) {
            throw new BizException("咨询不存在");
        }
        Consult row = consultMapper.selectById(id);
        if (row == null) {
            throw new BizException("咨询不存在");
        }
        return row;
    }

    private List<ConsultViews.AdminItem> toAdminItems(List<Consult> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Map<Long, String> tails = phoneTailOf(rows);
        return rows.stream().map(c -> toAdminItem(c, tails.get(c.getMemberId()))).toList();
    }

    private ConsultViews.AdminItem toAdminItem(Consult c, String phoneTail) {
        return new ConsultViews.AdminItem(c.getId(), ConsultViews.noOf(c.getId()), c.getSpuId(), c.getSpuName(),
                c.getSkuId(), c.getMemberId(), c.getMemberName(), phoneTail, c.getQuestion(), c.getStatus(),
                ConsultViews.statusNameOf(c.getStatus()), c.getReplyContent(), ts(c.getRepliedAt()),
                c.getRepliedBy(), ts(c.getCreatedAt()));
    }

    /** 一次 IN 取手机号后 4 位：同名昵称时客服要能区分人，逐行查会员会变成 N 次查询。 */
    private Map<Long, String> phoneTailOf(List<Consult> rows) {
        List<Long> memberIds = rows.stream().map(Consult::getMemberId).filter(id -> id != null && id > 0)
                .distinct().toList();
        if (memberIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<Member> members = memberMapper.selectBatchIds(new ArrayList<>(memberIds));
        Map<Long, String> result = new LinkedHashMap<>();
        for (Member member : members) {
            String phone = member.getPhone();
            if (phone != null && phone.length() >= 4) {
                result.put(member.getId(), phone.substring(phone.length() - 4));
            }
        }
        return result;
    }

    /** 商品主图：列表只下发图片，不下发整条商品；一次 IN 查回避免逐行查询。 */
    private Map<Long, String> mainImagesOf(List<Long> spuIds) {
        if (spuIds == null || spuIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<Spu> spus = spuMapper.selectBatchIds(new ArrayList<>(spuIds));
        return spus.stream().filter(s -> s.getMainImage() != null)
                .collect(Collectors.toMap(Spu::getId, Spu::getMainImage, (a, b) -> a));
    }

    /** 昵称快照：有昵称用昵称，否则用脱敏手机号（与评价的昵称口径一致）。 */
    private String nicknameOf(Long memberId) {
        Member member = memberMapper.selectById(memberId);
        if (member == null) {
            return UNKNOWN_MEMBER + memberId;
        }
        if (member.getNickname() != null && !member.getNickname().isBlank()) {
            return member.getNickname().trim();
        }
        return maskPhone(member.getPhone());
    }

    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) {
            return UNKNOWN_MEMBER;
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    private String clipName(String name) {
        if (name == null || name.isBlank()) {
            return "商品";
        }
        return name.length() > 128 ? name.substring(0, 128) : name;
    }

    private String keywordOf(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.length() > KEYWORD_MAX ? trimmed.substring(0, KEYWORD_MAX) : trimmed;
    }

    private int daysOf(Integer days, int fallback) {
        if (days == null || !DAY_OPTIONS.contains(days)) {
            return fallback;
        }
        return days;
    }

    private long longOf(Map<String, Object> row, String key) {
        if (row == null) {
            return 0L;
        }
        Object value = row.get(key);
        if (value instanceof Number number) {
            return number.longValue();
        }
        return 0L;
    }

    private String ts(LocalDateTime time) {
        return time == null ? null : TS.format(time);
    }
}
