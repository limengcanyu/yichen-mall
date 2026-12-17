package com.yichen.mall.comment.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.comment.dto.CommentCreateRequest;
import com.yichen.mall.comment.entity.Comment;
import com.yichen.mall.comment.mapper.CommentMapper;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.storage.StorageProperties;
import com.yichen.mall.member.entity.Member;
import com.yichen.mall.member.mapper.MemberMapper;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderItem;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 商品评价服务：提交、展示、审核与评分回写。
 *
 * <p>不变量：
 * <ul>
 *   <li>只有「已完成」订单的明细可评价，且必须归属下单人；</li>
 *   <li>一条订单明细只允许一条评价（代码校验 + 唯一索引双保险）；</li>
 *   <li>商品评分与评价数只统计 {@code status=1} 的评价，隐藏后立即重算。</li>
 * </ul>
 */
@Service
public class CommentService {

    private static final long DEFAULT_TENANT_ID = 0L;
    private static final long DEFAULT_PAGE_SIZE = 10L;
    private static final int STATUS_VISIBLE = 1;
    private static final int STATUS_HIDDEN = 2;
    private static final String ANONYMOUS_NAME = "匿名用户";
    private static final String GUEST_NAME = "游客用户";
    private static final int CONTENT_MAX = 500;
    private static final int IMAGE_MAX = 3;

    private final CommentMapper commentMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final SpuMapper spuMapper;
    private final MemberMapper memberMapper;
    private final StorageProperties storageProperties;

    public CommentService(CommentMapper commentMapper, OrderMapper orderMapper, OrderItemMapper orderItemMapper,
                          SpuMapper spuMapper, MemberMapper memberMapper,
                          StorageProperties storageProperties) {
        this.commentMapper = commentMapper;
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.spuMapper = spuMapper;
        this.memberMapper = memberMapper;
        this.storageProperties = storageProperties;
    }

    // ------------------------------------------------------------------ 买家端

    /**
     * 提交评价。校验订单归属、订单已完成、明细未评过。
     *
     * @return 新评价 ID
     */
    @Transactional
    public Long create(Long userId, CommentCreateRequest request) {
        OrderItem item = orderItemMapper.selectById(request.getOrderItemId());
        if (item == null) {
            throw new BizException("订单明细不存在");
        }
        Order order = orderMapper.selectById(item.getOrderId());
        if (order == null || !order.getUserId().equals(userId)) {
            throw new BizException("该订单不属于当前账号，无法评价");
        }
        if (order.getStatus() == null || order.getStatus() != OrderStatus.COMPLETED.getCode()) {
            throw new BizException("订单完成后才能评价");
        }
        Long existed = commentMapper.selectCount(new LambdaQueryWrapper<Comment>()
                .eq(Comment::getOrderItemId, request.getOrderItemId()));
        if (existed != null && existed > 0) {
            throw new BizException("该商品已评价过，不能重复评价");
        }
        List<String> images = sanitizeImages(request.getImages());
        boolean anonymous = Boolean.TRUE.equals(request.getAnonymous());
        String content = request.getContent() == null ? null : request.getContent().trim();
        if (content != null && content.length() > CONTENT_MAX) {
            throw new BizException("评价内容最多 " + CONTENT_MAX + " 字");
        }

        Comment comment = new Comment();
        comment.setSpuId(item.getSpuId());
        comment.setSkuId(item.getSkuId());
        comment.setOrderId(order.getId());
        comment.setOrderItemId(item.getId());
        comment.setMemberId(userId);
        comment.setMemberNickname(nicknameOf(userId, anonymous));
        comment.setScore(request.getScore());
        comment.setContent(content);
        comment.setImages(images.isEmpty() ? null : String.join(",", images));
        comment.setIsAnonymous(anonymous ? 1 : 0);
        comment.setStatus(STATUS_VISIBLE);
        comment.setTenantId(DEFAULT_TENANT_ID);
        try {
            commentMapper.insert(comment);
        } catch (DuplicateKeyException e) {
            // 并发重复提交：唯一索引按「订单明细」兜底，转成业务提示而不是 500
            throw new BizException("该商品已评价过，不能重复评价");
        }

        recomputeSpu(item.getSpuId());
        return comment.getId();
    }

    /**
     * 商品评价分页（公开）。仅返回 status=1 的评价。
     *
     * @param withImage 只看有图评价
     */
    public PageResult<Map<String, Object>> mallPage(Long spuId, long pageNo, long pageSize, boolean withImage) {
        LambdaQueryWrapper<Comment> wrapper = new LambdaQueryWrapper<Comment>()
                .eq(Comment::getSpuId, spuId)
                .eq(Comment::getStatus, STATUS_VISIBLE)
                .isNotNull(withImage, Comment::getImages)
                .ne(withImage, Comment::getImages, "")
                .orderByDesc(Comment::getId);
        Page<Comment> page = commentMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)), wrapper);
        return PageResult.of(page.getTotal(), page.getRecords().stream().map(this::toView).toList());
    }

    /**
     * 商品评分汇总（公开）：均分、条数、各星级分布、好评率、有图数。
     */
    public Map<String, Object> summary(Long spuId) {
        List<Comment> all = commentMapper.selectList(new LambdaQueryWrapper<Comment>()
                .select(Comment::getScore, Comment::getImages)
                .eq(Comment::getSpuId, spuId)
                .eq(Comment::getStatus, STATUS_VISIBLE));

        Map<String, Integer> dist = new LinkedHashMap<>();
        for (int star = 5; star >= 1; star--) {
            dist.put("star" + star, 0);
        }
        int total = all.size();
        int sum = 0;
        int withImage = 0;
        int positive = 0;
        for (Comment c : all) {
            int score = c.getScore() == null ? 0 : c.getScore();
            sum += score;
            if (score >= 1 && score <= 5) {
                dist.merge("star" + score, 1, Integer::sum);
            }
            if (score >= 4) {
                positive++;
            }
            if (c.getImages() != null && !c.getImages().isBlank()) {
                withImage++;
            }
        }

        Map<String, Object> result = new HashMap<>();
        result.put("total", total);
        result.put("withImage", withImage);
        result.put("positiveRate", total == 0 ? 0 : Math.round(positive * 100f / total));
        result.put("score", total == 0 ? BigDecimal.ZERO
                : BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP));
        result.put("distribution", dist);
        return result;
    }

    /**
     * 某订单下各明细的评价状态，用于订单页按钮显示「去评价 / 已评价」。
     */
    public List<Map<String, Object>> listByOrder(Long userId, Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw new BizException("订单不存在");
        }
        List<OrderItem> items = orderItemMapper.selectList(new LambdaQueryWrapper<OrderItem>()
                .eq(OrderItem::getOrderId, orderId));
        if (items.isEmpty()) {
            return List.of();
        }
        Map<Long, Comment> byItem = commentMapper.selectList(new LambdaQueryWrapper<Comment>()
                        .in(Comment::getOrderItemId, items.stream().map(OrderItem::getId).toList()))
                .stream()
                .collect(Collectors.toMap(Comment::getOrderItemId, Function.identity(), (a, b) -> a));
        return items.stream().map(it -> {
            Map<String, Object> map = new HashMap<>();
            map.put("orderItemId", it.getId());
            map.put("spuId", it.getSpuId());
            map.put("skuName", it.getSkuName());
            Comment c = byItem.get(it.getId());
            map.put("commented", c != null);
            map.put("score", c == null ? null : c.getScore());
            map.put("commentId", c == null ? null : c.getId());
            return map;
        }).toList();
    }

    // ------------------------------------------------------------------ 管理端

    /**
     * 管理端评价分页。keyword 同时匹配评价内容、昵称与商品名。
     */
    public PageResult<Map<String, Object>> adminPage(long pageNo, long pageSize, Integer status,
                                                    Long spuId, String keyword) {
        LambdaQueryWrapper<Comment> wrapper = new LambdaQueryWrapper<Comment>()
                .eq(status != null, Comment::getStatus, status)
                .eq(spuId != null, Comment::getSpuId, spuId)
                .orderByDesc(Comment::getId);
        if (keyword != null && !keyword.isBlank()) {
            List<Long> matchedSpuIds = spuMapper.selectList(new LambdaQueryWrapper<Spu>()
                            .select(Spu::getId)
                            .like(Spu::getName, keyword))
                    .stream().map(Spu::getId).toList();
            wrapper.and(w -> {
                w.like(Comment::getContent, keyword).or().like(Comment::getMemberNickname, keyword);
                if (!matchedSpuIds.isEmpty()) {
                    w.or().in(Comment::getSpuId, matchedSpuIds);
                }
            });
        }
        Page<Comment> page = commentMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)), wrapper);
        Map<Long, Spu> spus = loadSpus(page.getRecords().stream().map(Comment::getSpuId).distinct().toList());
        List<Map<String, Object>> records = page.getRecords().stream().map(c -> {
            Map<String, Object> map = toView(c);
            map.put("status", c.getStatus());
            map.put("memberId", c.getMemberId());
            map.put("orderId", c.getOrderId());
            Spu spu = spus.get(c.getSpuId());
            map.put("spuName", spu == null ? "商品已删除" : spu.getName());
            map.put("spuImage", spu == null ? null : spu.getMainImage());
            return map;
        }).toList();
        return PageResult.of(page.getTotal(), records);
    }

    /** 显示 / 隐藏评价，并同步商品评分。 */
    @Transactional
    public void changeStatus(Long id, int status) {
        if (status != STATUS_VISIBLE && status != STATUS_HIDDEN) {
            throw new BizException("非法状态值");
        }
        Comment comment = requireComment(id);
        comment.setStatus(status);
        commentMapper.updateById(comment);
        recomputeSpu(comment.getSpuId());
    }

    /** 商家回复。 */
    public void reply(Long id, String reply) {
        Comment comment = requireComment(id);
        comment.setReply(reply == null ? null : reply.trim());
        comment.setReplyAt(LocalDateTime.now());
        commentMapper.updateById(comment);
    }

    // ------------------------------------------------------------------ 内部

    /** 重算商品评分与评价数（只统计显示中的评价），无评价则归零。 */
    private void recomputeSpu(Long spuId) {
        List<Comment> visible = commentMapper.selectList(new LambdaQueryWrapper<Comment>()
                .select(Comment::getScore)
                .eq(Comment::getSpuId, spuId)
                .eq(Comment::getStatus, STATUS_VISIBLE));
        Spu spu = spuMapper.selectById(spuId);
        if (spu == null) {
            return;
        }
        int total = visible.size();
        if (total == 0) {
            spu.setScore(BigDecimal.ZERO.setScale(1, RoundingMode.HALF_UP));
            spu.setCommentCount(0);
        } else {
            int sum = visible.stream().mapToInt(c -> c.getScore() == null ? 0 : c.getScore()).sum();
            spu.setScore(BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP));
            spu.setCommentCount(total);
        }
        spuMapper.updateById(spu);
    }

    private Comment requireComment(Long id) {
        Comment comment = commentMapper.selectById(id);
        if (comment == null) {
            throw new BizException("评价不存在");
        }
        return comment;
    }

    private Map<Long, Spu> loadSpus(List<Long> spuIds) {
        if (spuIds.isEmpty()) {
            return Map.of();
        }
        return spuMapper.selectBatchIds(spuIds).stream()
                .collect(Collectors.toMap(Spu::getId, Function.identity(), (a, b) -> a));
    }

    /**
     * 昵称快照：匿名统一显示「匿名用户」；会员取昵称，无昵称则手机号脱敏；
     * 游客订单（负数 userId）显示「游客用户」。
     */
    private String nicknameOf(Long userId, boolean anonymous) {
        if (anonymous) {
            return ANONYMOUS_NAME;
        }
        if (userId == null || userId <= 0) {
            return GUEST_NAME;
        }
        Member member = memberMapper.selectById(userId);
        if (member == null) {
            return "会员" + userId;
        }
        if (member.getNickname() != null && !member.getNickname().isBlank()) {
            return member.getNickname();
        }
        return maskPhone(member.getPhone());
    }

    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) {
            return "会员";
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    /** 过滤空串与非法协议，最多 3 张，避免把任意文本当图片地址存库。 */
    private List<String> sanitizeImages(List<String> images) {
        if (images == null || images.isEmpty()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (String url : images) {
            if (url == null || url.isBlank()) {
                continue;
            }
            String trimmed = url.trim();
            if (!isOwnStorageUrl(trimmed)) {
                throw new BizException("图片地址必须来自本站上传结果");
            }
            result.add(trimmed);
            if (result.size() >= IMAGE_MAX) {
                break;
            }
        }
        return result;
    }

    /**
     * 评价图只允许本站存储地址：本地存储的 {@code /uploads/...} 或对象存储的对外基地址。
     *
     * <p>拒绝任意外链，避免把评价区当成图床/引用追踪的跳板。
     */
    private boolean isOwnStorageUrl(String url) {
        String prefix = storageProperties.getUrlPrefix();
        if (prefix != null && !prefix.isBlank()) {
            String normalized = prefix.endsWith("/") ? prefix : prefix + "/";
            if (url.startsWith(normalized)) {
                return true;
            }
        }
        String publicUrl = storageProperties.getPublicUrl();
        if (publicUrl != null && !publicUrl.isBlank()) {
            String normalized = publicUrl.endsWith("/") ? publicUrl : publicUrl + "/";
            if (url.startsWith(normalized)) {
                return true;
            }
        }
        String endpoint = storageProperties.getEndpoint();
        if (endpoint != null && !endpoint.isBlank()) {
            String normalized = endpoint.endsWith("/") ? endpoint : endpoint + "/";
            return url.startsWith(normalized);
        }
        return false;
    }

    private Map<String, Object> toView(Comment c) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", c.getId());
        map.put("spuId", c.getSpuId());
        map.put("skuId", c.getSkuId());
        map.put("nickname", c.getMemberNickname());
        map.put("score", c.getScore());
        map.put("content", c.getContent());
        map.put("images", c.getImages() == null || c.getImages().isBlank()
                ? List.of() : List.of(c.getImages().split(",")));
        map.put("anonymous", c.getIsAnonymous() != null && c.getIsAnonymous() == 1);
        map.put("reply", c.getReply());
        map.put("replyAt", c.getReplyAt());
        map.put("createdAt", c.getCreatedAt());
        return map;
    }
}
