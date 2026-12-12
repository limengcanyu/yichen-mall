package com.yichen.mall.comment.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.yichen.mall.comment.dto.CommentCreateRequest;
import com.yichen.mall.comment.entity.Comment;
import com.yichen.mall.comment.mapper.CommentMapper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.member.entity.Member;
import com.yichen.mall.member.mapper.MemberMapper;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderItem;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 评价域纯逻辑单测：评分汇总、昵称快照、图片过滤、状态校验、评分回写。
 * 全部用 Mockito mock 掉 mapper，不依赖数据库，CI 友好。
 */
@ExtendWith(MockitoExtension.class)
class CommentServiceTest {

    @Mock
    private CommentMapper commentMapper;
    @Mock
    private OrderMapper orderMapper;
    @Mock
    private OrderItemMapper orderItemMapper;
    @Mock
    private SpuMapper spuMapper;
    @Mock
    private MemberMapper memberMapper;

    @InjectMocks
    private CommentService service;

    /** LambdaQueryWrapper 需要实体元数据缓存；纯单测无 Spring 容器，手动初始化。 */
    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Comment.class);
        TableInfoHelper.initTableInfo(assistant, Spu.class);
        TableInfoHelper.initTableInfo(assistant, Order.class);
        TableInfoHelper.initTableInfo(assistant, OrderItem.class);
        TableInfoHelper.initTableInfo(assistant, Member.class);
    }

    // ------------------------------------------------------------------ 评分汇总

    @Test
    void summaryEmpty() {
        when(commentMapper.selectList(any())).thenReturn(List.of());
        Map<String, Object> r = service.summary(1L);
        assertEquals(0, r.get("total"));
        assertEquals(BigDecimal.ZERO, r.get("score"));
        assertEquals(0, r.get("positiveRate"));
        @SuppressWarnings("unchecked")
        Map<String, Integer> dist = (Map<String, Integer>) r.get("distribution");
        assertEquals(0, dist.get("star5"));
        assertEquals(0, dist.get("star1"));
    }

    @Test
    void summaryComputesAverageDistributionAndPositiveRate() {
        // 5星,4星,3星,3星,1星 => 均分 16/5=3.2，好评(>=4) 2/5=40%，有图 1
        when(commentMapper.selectList(any())).thenReturn(List.of(
                comment(5, "http://x/a.png"),
                comment(4, null),
                comment(3, ""),
                comment(3, null),
                comment(1, null)));
        Map<String, Object> r = service.summary(1L);
        assertEquals(5, r.get("total"));
        assertEquals(new BigDecimal("3.2"), r.get("score"));
        assertEquals(40, r.get("positiveRate"));
        assertEquals(1, r.get("withImage"));
        @SuppressWarnings("unchecked")
        Map<String, Integer> dist = (Map<String, Integer>) r.get("distribution");
        assertEquals(1, dist.get("star5"));
        assertEquals(1, dist.get("star4"));
        assertEquals(2, dist.get("star3"));
        assertEquals(0, dist.get("star2"));
        assertEquals(1, dist.get("star1"));
    }

    @Test
    void summaryRoundsAverageToOneDecimal() {
        // 5,4,4 => 13/3 = 4.3（HALF_UP）
        when(commentMapper.selectList(any())).thenReturn(List.of(
                comment(5, null), comment(4, null), comment(4, null)));
        assertEquals(new BigDecimal("4.3"), service.summary(1L).get("score"));
    }

    // ------------------------------------------------------------------ 状态校验

    @Test
    void changeStatusRejectsInvalidValue() {
        BizException ex = assertThrows(BizException.class, () -> service.changeStatus(1L, 9));
        assertEquals("非法状态值", ex.getMessage());
        verify(commentMapper, never()).updateById(any(Comment.class));
    }

    // ------------------------------------------------------------------ 提交评价

    @Test
    void createRejectsOrderNotBelongingToUser() {
        OrderItem item = new OrderItem();
        item.setId(11L);
        item.setOrderId(100L);
        item.setSpuId(200L);
        Order order = new Order();
        order.setId(100L);
        order.setUserId(999L); // 他人订单
        order.setStatus(OrderStatus.COMPLETED.getCode());
        when(orderItemMapper.selectById(11L)).thenReturn(item);
        when(orderMapper.selectById(100L)).thenReturn(order);

        BizException ex = assertThrows(BizException.class,
                () -> service.create(5L, request(11L, 5)));
        assertEquals("该订单不属于当前账号，无法评价", ex.getMessage());
        verify(commentMapper, never()).insert(any(Comment.class));
    }

    @Test
    void createRejectsUnfinishedOrder() {
        OrderItem item = new OrderItem();
        item.setId(11L);
        item.setOrderId(100L);
        Order order = new Order();
        order.setId(100L);
        order.setUserId(5L);
        order.setStatus(OrderStatus.PAID.getCode()); // 已支付未发货
        when(orderItemMapper.selectById(11L)).thenReturn(item);
        when(orderMapper.selectById(100L)).thenReturn(order);

        BizException ex = assertThrows(BizException.class,
                () -> service.create(5L, request(11L, 5)));
        assertEquals("订单完成后才能评价", ex.getMessage());
    }

    @Test
    void createRejectsDuplicate() {
        OrderItem item = new OrderItem();
        item.setId(11L);
        item.setOrderId(100L);
        Order order = new Order();
        order.setId(100L);
        order.setUserId(5L);
        order.setStatus(OrderStatus.COMPLETED.getCode());
        when(orderItemMapper.selectById(11L)).thenReturn(item);
        when(orderMapper.selectById(100L)).thenReturn(order);
        when(commentMapper.selectCount(any())).thenReturn(1L);

        BizException ex = assertThrows(BizException.class,
                () -> service.create(5L, request(11L, 5)));
        assertEquals("该商品已评价过，不能重复评价", ex.getMessage());
    }

    @Test
    void createRejectsIllegalImageProtocol() {
        OrderItem item = new OrderItem();
        item.setId(11L);
        item.setOrderId(100L);
        Order order = new Order();
        order.setId(100L);
        order.setUserId(5L);
        order.setStatus(OrderStatus.COMPLETED.getCode());
        when(orderItemMapper.selectById(11L)).thenReturn(item);
        when(orderMapper.selectById(100L)).thenReturn(order);
        when(commentMapper.selectCount(any())).thenReturn(0L);
        CommentCreateRequest req = request(11L, 5);
        req.setImages(List.of("javascript:alert(1)"));

        BizException ex = assertThrows(BizException.class, () -> service.create(5L, req));
        assertEquals("图片地址不合法", ex.getMessage());
    }

    @Test
    void createSnapshotsMemberNicknameAndRecomputesScore() {
        Comment inserted = prepareCompletedOrder(5L);
        Member member = new Member();
        member.setId(5L);
        member.setNickname("张三");
        when(memberMapper.selectById(5L)).thenReturn(member);
        when(commentMapper.selectList(any())).thenReturn(List.of(comment(5, null)));
        Spu spu = new Spu();
        spu.setId(200L);
        when(spuMapper.selectById(200L)).thenReturn(spu);

        CommentCreateRequest req = request(11L, 5);
        req.setContent("  很好  ");
        req.setImages(List.of("https://x/a.png"));
        service.create(5L, req);

        ArgumentCaptor<Comment> cap = ArgumentCaptor.forClass(Comment.class);
        verify(commentMapper).insert(cap.capture());
        Comment saved = cap.getValue();
        assertEquals("张三", saved.getMemberNickname());
        assertEquals("很好", saved.getContent());
        assertEquals("https://x/a.png", saved.getImages());
        assertEquals(1, saved.getStatus());
        assertEquals(0, saved.getIsAnonymous());
        assertNotNull(inserted);
        // 评分回写：visible 仅一条 5 星
        assertEquals(new BigDecimal("5.0"), spu.getScore());
        assertEquals(1, spu.getCommentCount());
        verify(spuMapper).updateById(spu);
    }

    @Test
    void createAnonymousUsesFixedNickname() {
        prepareCompletedOrder(5L);
        when(commentMapper.selectList(any())).thenReturn(List.of());
        Spu spu = new Spu();
        spu.setId(200L);
        when(spuMapper.selectById(200L)).thenReturn(spu);

        CommentCreateRequest req = request(11L, 4);
        req.setAnonymous(true);
        service.create(5L, req);

        ArgumentCaptor<Comment> cap = ArgumentCaptor.forClass(Comment.class);
        verify(commentMapper).insert(cap.capture());
        assertEquals("匿名用户", cap.getValue().getMemberNickname());
        assertEquals(1, cap.getValue().getIsAnonymous());
        verify(memberMapper, never()).selectById(any());
    }

    @Test
    void createGuestUsesGuestNickname() {
        prepareCompletedOrder(-100L); // 游客负数 userId
        when(commentMapper.selectList(any())).thenReturn(List.of());
        Spu spu = new Spu();
        spu.setId(200L);
        when(spuMapper.selectById(200L)).thenReturn(spu);

        service.create(-100L, request(11L, 3));

        ArgumentCaptor<Comment> cap = ArgumentCaptor.forClass(Comment.class);
        verify(commentMapper).insert(cap.capture());
        assertEquals("游客用户", cap.getValue().getMemberNickname());
        verify(memberMapper, never()).selectById(any());
    }

    @Test
    void createKeepsOnlyFirstThreeImages() {
        prepareCompletedOrder(5L);
        Member member = new Member();
        member.setId(5L);
        member.setNickname("张三");
        when(memberMapper.selectById(5L)).thenReturn(member);
        when(commentMapper.selectList(any())).thenReturn(List.of());
        Spu spu = new Spu();
        spu.setId(200L);
        when(spuMapper.selectById(200L)).thenReturn(spu);

        CommentCreateRequest req = request(11L, 5);
        req.setImages(List.of("https://x/1.png", "https://x/2.png", "https://x/3.png", "https://x/4.png"));
        service.create(5L, req);

        ArgumentCaptor<Comment> cap = ArgumentCaptor.forClass(Comment.class);
        verify(commentMapper).insert(cap.capture());
        assertEquals("https://x/1.png,https://x/2.png,https://x/3.png", cap.getValue().getImages());
    }

    // ------------------------------------------------------------------ helpers

    /** 准备一笔已完成订单及其明细，返回可复用的占位对象。 */
    private Comment prepareCompletedOrder(Long userId) {
        OrderItem item = new OrderItem();
        item.setId(11L);
        item.setOrderId(100L);
        item.setSpuId(200L);
        Order order = new Order();
        order.setId(100L);
        order.setUserId(userId);
        order.setStatus(OrderStatus.COMPLETED.getCode());
        when(orderItemMapper.selectById(11L)).thenReturn(item);
        when(orderMapper.selectById(100L)).thenReturn(order);
        when(commentMapper.selectCount(any())).thenReturn(0L);
        return new Comment();
    }

    private CommentCreateRequest request(Long orderItemId, int score) {
        CommentCreateRequest req = new CommentCreateRequest();
        req.setOrderItemId(orderItemId);
        req.setScore(score);
        return req;
    }

    private Comment comment(int score, String images) {
        Comment c = new Comment();
        c.setScore(score);
        c.setImages(images);
        return c;
    }
}
