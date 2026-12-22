package com.yichen.mall.comment.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.yichen.mall.comment.dto.CommentCreateRequest;
import com.yichen.mall.comment.dto.CommentCreateResult;
import com.yichen.mall.comment.dto.CommentQuery;
import com.yichen.mall.comment.dto.CommentShopSummary;
import com.yichen.mall.comment.entity.Comment;
import com.yichen.mall.comment.mapper.CommentMapper;
import com.yichen.mall.framework.storage.StorageProperties;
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
import com.yichen.mall.trade.service.PointService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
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
    @Mock
    private CommentRewardRuleService rewardRuleService;
    @Mock
    private PointService pointService;
    private final StorageProperties storageProperties = new StorageProperties();

    private CommentService service;

    private static final String IMAGE_BASE = "http://localhost:9000/yichen-mall/comment/";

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

    @BeforeEach
    void setUpService() {
        storageProperties.setUrlPrefix("/uploads");
        storageProperties.setPublicUrl("http://localhost:9000");
        storageProperties.setEndpoint("http://localhost:9000");
        service = new CommentService(commentMapper, orderMapper, orderItemMapper, spuMapper,
                memberMapper, rewardRuleService, pointService, storageProperties);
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
    void createRejectsImageOutsideOwnStorage() {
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
        assertTrue(ex.getMessage().contains("本站"));

        req.setImages(List.of("https://evil.example.com/track.png"));
        BizException external = assertThrows(BizException.class, () -> service.create(5L, req));
        assertTrue(external.getMessage().contains("本站"));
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
        req.setImages(List.of(IMAGE_BASE + "a.png"));
        service.create(5L, req);

        ArgumentCaptor<Comment> cap = ArgumentCaptor.forClass(Comment.class);
        verify(commentMapper).insert(cap.capture());
        Comment saved = cap.getValue();
        assertEquals("张三", saved.getMemberNickname());
        assertEquals("很好", saved.getContent());
        assertEquals(IMAGE_BASE + "a.png", saved.getImages());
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
        req.setImages(List.of(IMAGE_BASE + "1.png", IMAGE_BASE + "2.png",
                IMAGE_BASE + "3.png", IMAGE_BASE + "4.png"));
        service.create(5L, req);

        ArgumentCaptor<Comment> cap = ArgumentCaptor.forClass(Comment.class);
        verify(commentMapper).insert(cap.capture());
        assertEquals(IMAGE_BASE + "1.png," + IMAGE_BASE + "2.png," + IMAGE_BASE + "3.png",
                cap.getValue().getImages());
    }

    // ------------------------------------------------------------------ 公开分页与汇总

    @Test
    void mallPageClampsAndSplitsImages() {
        Comment c = comment(5, IMAGE_BASE + "1.png," + IMAGE_BASE + "2.png");
        c.setId(9L);
        c.setSpuId(200L);
        Page<Comment> page = new Page<>();
        page.setRecords(List.of(c));
        page.setTotal(1);
        when(commentMapper.selectPage(any(Page.class), any())).thenReturn(page);

        var result = service.mallPage(200L, -3, 100_000, false);

        assertEquals(1, result.getTotal());
        assertEquals(9L, result.getRecords().get(0).get("id"));
        assertEquals(List.of(IMAGE_BASE + "1.png", IMAGE_BASE + "2.png"),
                result.getRecords().get(0).get("images"));
        assertFalse((Boolean) result.getRecords().get(0).get("anonymous"));
    }

    @Test
    void mallPageEmptyImagesBecomeEmptyList() {
        Comment c = comment(4, null);
        c.setId(10L);
        Page<Comment> page = new Page<>();
        page.setRecords(List.of(c));
        page.setTotal(1);
        when(commentMapper.selectPage(any(Page.class), any())).thenReturn(page);

        assertEquals(List.of(), service.mallPage(200L, 1, 10, false).getRecords().get(0).get("images"));
    }

    // ------------------------------------------------------------------ 订单评价状态

    @Test
    void listByOrderRejectsOtherUsersOrder() {
        Order order = new Order();
        order.setId(100L);
        order.setUserId(999L);
        when(orderMapper.selectById(100L)).thenReturn(order);

        BizException ex = assertThrows(BizException.class, () -> service.listByOrder(5L, 100L));
        assertEquals("订单不存在", ex.getMessage());
    }

    @Test
    void listByOrderReturnsEmptyWhenNoItems() {
        Order order = new Order();
        order.setId(100L);
        order.setUserId(5L);
        when(orderMapper.selectById(100L)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of());

        assertTrue(service.listByOrder(5L, 100L).isEmpty());
    }

    @Test
    void listByOrderMarksCommentedItem() {
        Order order = new Order();
        order.setId(100L);
        order.setUserId(5L);
        when(orderMapper.selectById(100L)).thenReturn(order);
        OrderItem item = new OrderItem();
        item.setId(11L);
        item.setSpuId(200L);
        item.setSkuName("灰枣 500g");
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item));
        Comment c = comment(5, null);
        c.setId(9L);
        c.setOrderItemId(11L);
        when(commentMapper.selectList(any())).thenReturn(List.of(c));

        Map<String, Object> row = service.listByOrder(5L, 100L).get(0);

        assertEquals(true, row.get("commented"));
        assertEquals(9L, row.get("commentId"));
        assertEquals("灰枣 500g", row.get("skuName"));
    }

    // ------------------------------------------------------------------ 管理端

    @Test
    @SuppressWarnings("unchecked")
    void adminPageJoinsSpuNameAndPlaceholder() {
        Comment c = comment(5, null);
        c.setId(9L);
        c.setSpuId(200L);
        c.setStatus(1);
        c.setMemberId(5L);
        c.setOrderId(100L);
        Comment orphan = comment(3, null);
        orphan.setId(10L);
        orphan.setSpuId(201L);
        Page<Comment> page = new Page<>();
        page.setRecords(List.of(c, orphan));
        page.setTotal(2);
        when(commentMapper.selectPage(any(Page.class), any())).thenReturn(page);
        Spu spu = new Spu();
        spu.setId(200L);
        spu.setName("新疆灰枣");
        spu.setMainImage("/goods/dates.svg");
        when(spuMapper.selectBatchIds(any())).thenReturn(List.of(spu));

        var result = service.adminPage(1, 10, 1, null, null);

        assertEquals(2, result.getTotal());
        Map<String, Object> first = result.getRecords().get(0);
        assertEquals("新疆灰枣", first.get("spuName"));
        assertEquals("/goods/dates.svg", first.get("spuImage"));
        assertEquals("商品已删除", result.getRecords().get(1).get("spuName"));
        assertNull(result.getRecords().get(1).get("spuImage"));
    }

    @Test
    void adminPageKeywordSearchesSpuNames() {
        Page<Comment> page = new Page<>();
        page.setRecords(List.of());
        page.setTotal(0);
        when(spuMapper.selectList(any())).thenReturn(List.of());
        when(commentMapper.selectPage(any(Page.class), any())).thenReturn(page);

        service.adminPage(1, 10, null, null, "灰枣");

        verify(commentMapper).selectPage(any(Page.class), any());
    }

    @Test
    void changeStatusHidesAndZeroesSpuScore() {
        Comment c = comment(5, null);
        c.setId(9L);
        c.setSpuId(200L);
        c.setStatus(1);
        when(commentMapper.selectById(9L)).thenReturn(c);
        when(commentMapper.selectList(any())).thenReturn(List.of());
        Spu spu = new Spu();
        spu.setId(200L);
        spu.setScore(new BigDecimal("4.5"));
        spu.setCommentCount(3);
        when(spuMapper.selectById(200L)).thenReturn(spu);

        service.changeStatus(9L, 2);

        verify(commentMapper).updateById(c);
        assertEquals(2, c.getStatus());
        assertEquals(BigDecimal.ZERO.setScale(1), spu.getScore());
        assertEquals(0, spu.getCommentCount());
    }

    @Test
    void replyTrimsAndStampsTime() {
        Comment c = comment(5, null);
        c.setId(9L);
        when(commentMapper.selectById(9L)).thenReturn(c);

        service.reply(9L, "  感谢支持  ");

        assertEquals("感谢支持", c.getReply());
        assertNotNull(c.getReplyAt());
        verify(commentMapper).updateById(c);
    }

    @Test
    void changeStatusRejectsMissingComment() {
        when(commentMapper.selectById(9L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.changeStatus(9L, 1));
        assertEquals("评价不存在", ex.getMessage());
    }

    // ------------------------------------------------------------------ 提交评价补充

    @Test
    void createRejectsMissingOrderItem() {
        when(orderItemMapper.selectById(11L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.create(5L, request(11L, 5)));
        assertEquals("订单明细不存在", ex.getMessage());
    }

    @Test
    void createRejectsTooLongContent() {
        prepareCompletedOrder(5L);
        CommentCreateRequest req = request(11L, 5);
        req.setContent("x".repeat(501));

        BizException ex = assertThrows(BizException.class, () -> service.create(5L, req));
        assertTrue(ex.getMessage().contains("500"));
    }

    @Test
    void createSkipsRecomputeWhenSpuMissing() {
        prepareCompletedOrder(5L);
        when(commentMapper.selectList(any())).thenReturn(List.of());
        when(spuMapper.selectById(200L)).thenReturn(null);

        service.create(5L, request(11L, 5));

        verify(commentMapper).insert(any(Comment.class));
        verify(spuMapper, never()).updateById(any(Spu.class));
    }

    // ------------------------------------------------------------------ 评价奖励（M33）

    @Test
    void createGrantsImageRewardToMember() {
        prepareCompletedOrder(5L);
        Member member = new Member();
        member.setId(5L);
        member.setNickname("张三");
        when(memberMapper.selectById(5L)).thenReturn(member);
        when(commentMapper.selectList(any())).thenReturn(List.of());
        Spu spu = new Spu();
        spu.setId(200L);
        when(spuMapper.selectById(200L)).thenReturn(spu);
        when(rewardRuleService.rewardOf(true)).thenReturn(30);
        when(pointService.grantCommentReward(eq(5L), eq(30), any(), any())).thenReturn(30);

        CommentCreateRequest req = request(11L, 5);
        req.setImages(List.of(IMAGE_BASE + "a.png"));
        CommentCreateResult result = service.create(5L, req);

        assertEquals(30, result.getRewardPoints());
        verify(pointService).grantCommentReward(eq(5L), eq(30), any(), argThat(remark -> remark.contains("带图")));
        verify(commentMapper).markRewardPoints(any(), eq(30));
    }

    @Test
    void createGrantsTextRewardWithoutImage() {
        prepareCompletedOrder(5L);
        Member member = new Member();
        member.setId(5L);
        member.setNickname("张三");
        when(memberMapper.selectById(5L)).thenReturn(member);
        when(commentMapper.selectList(any())).thenReturn(List.of());
        Spu spu = new Spu();
        spu.setId(200L);
        when(spuMapper.selectById(200L)).thenReturn(spu);
        when(rewardRuleService.rewardOf(false)).thenReturn(10);
        when(pointService.grantCommentReward(eq(5L), eq(10), any(), any())).thenReturn(10);

        CommentCreateResult result = service.create(5L, request(11L, 4));

        assertEquals(10, result.getRewardPoints());
        verify(commentMapper).markRewardPoints(any(), eq(10));
    }

    @Test
    void createSkipsRewardForGuest() {
        prepareCompletedOrder(-100L);
        when(commentMapper.selectList(any())).thenReturn(List.of());
        Spu spu = new Spu();
        spu.setId(200L);
        when(spuMapper.selectById(200L)).thenReturn(spu);

        CommentCreateResult result = service.create(-100L, request(11L, 5));

        assertEquals(0, result.getRewardPoints());
        verify(rewardRuleService, never()).rewardOf(anyBoolean());
        verify(pointService, never()).grantCommentReward(any(), anyInt(), any(), any());
        verify(commentMapper, never()).markRewardPoints(any(), anyInt());
    }

    @Test
    void createKeepsCommentWhenRewardGrantFails() {
        prepareCompletedOrder(5L);
        Member member = new Member();
        member.setId(5L);
        member.setNickname("张三");
        when(memberMapper.selectById(5L)).thenReturn(member);
        when(commentMapper.selectList(any())).thenReturn(List.of());
        Spu spu = new Spu();
        spu.setId(200L);
        when(spuMapper.selectById(200L)).thenReturn(spu);
        when(rewardRuleService.rewardOf(false)).thenReturn(10);
        when(pointService.grantCommentReward(any(), anyInt(), any(), any())).thenReturn(0);

        CommentCreateResult result = service.create(5L, request(11L, 5));

        assertEquals(0, result.getRewardPoints());
        verify(commentMapper).insert(any(Comment.class));
        verify(commentMapper, never()).markRewardPoints(any(), anyInt());
    }

    @Test
    void createSkipsRewardWhenRuleReturnsZero() {
        prepareCompletedOrder(5L);
        Member member = new Member();
        member.setId(5L);
        member.setNickname("张三");
        when(memberMapper.selectById(5L)).thenReturn(member);
        when(commentMapper.selectList(any())).thenReturn(List.of());
        Spu spu = new Spu();
        spu.setId(200L);
        when(spuMapper.selectById(200L)).thenReturn(spu);
        when(rewardRuleService.rewardOf(false)).thenReturn(0);

        assertEquals(0, service.create(5L, request(11L, 5)).getRewardPoints());
        verify(pointService, never()).grantCommentReward(any(), anyInt(), any(), any());
    }

    // ------------------------------------------------------------------ 店铺级汇总（M27）

    @Test
    void shopSummaryEmptyReturnsZeroScale() {
        when(commentMapper.selectShopSummary(any())).thenReturn(new HashMap<>());

        CommentShopSummary summary = service.summaryOfShop();

        assertEquals(0L, summary.total());
        assertEquals(new BigDecimal("0.0"), summary.avgScore());
        assertEquals(new BigDecimal("0.0"), summary.positiveRate());
        assertEquals(0L, summary.dist().get("star5"));
        assertEquals(0L, summary.dist().get("star1"));
        assertEquals(5, summary.dist().size());
    }

    @Test
    void shopSummaryComputesAveragePositiveRateAndDistribution() {
        // 显示中 10 条：5★6、4★3、3★1，已回复 2、待回复 8；另 2 条隐藏
        Map<String, Object> row = new HashMap<>();
        row.put("total", 12L);
        row.put("visible", 10L);
        row.put("hidden", 2L);
        row.put("replied", 2L);
        row.put("pending_reply", 8L);
        row.put("with_image", 4L);
        row.put("score_sum", 45L);
        row.put("positive", 9L);
        row.put("star5", 6L);
        row.put("star4", 3L);
        row.put("star3", 1L);
        row.put("star2", 0L);
        row.put("star1", 0L);
        row.put("last7", 5L);
        when(commentMapper.selectShopSummary(any())).thenReturn(row);

        CommentShopSummary summary = service.summaryOfShop();

        assertEquals(12L, summary.total());
        assertEquals(10L, summary.visible());
        assertEquals(2L, summary.hidden());
        assertEquals(8L, summary.pendingReply());
        assertEquals(4L, summary.withImage());
        assertEquals(new BigDecimal("4.5"), summary.avgScore());
        assertEquals(new BigDecimal("90.0"), summary.positiveRate());
        assertEquals(6L, summary.dist().get("star5"));
        assertEquals(5L, summary.last7Days());
    }

    // ------------------------------------------------------------------ 管理端筛选（M27）

    @Test
    void adminPageRejectsReversedDateRange() {
        CommentQuery query = new CommentQuery();
        query.setFrom(LocalDate.of(2026, 12, 21));
        query.setTo(LocalDate.of(2026, 12, 1));

        BizException ex = assertThrows(BizException.class, () -> service.adminPage(1, 10, query));
        assertEquals("开始日期不能晚于结束日期", ex.getMessage());
    }

    @Test
    void adminPageRejectsIllegalScore() {
        CommentQuery query = new CommentQuery();
        query.setScore(6);

        BizException ex = assertThrows(BizException.class, () -> service.adminPage(1, 10, query));
        assertEquals("评分只能是 1~5", ex.getMessage());
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminPageAppliesRepliedScoreAndDateFilters() {
        stubEmptyPage();
        CommentQuery query = new CommentQuery();
        query.setScore(1);
        query.setReplied(false);
        query.setWithImage(true);
        query.setFrom(LocalDate.of(2026, 12, 1));
        query.setTo(LocalDate.of(2026, 12, 21));

        service.adminPage(1, 10, query);

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<Comment>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(commentMapper).selectPage(any(), captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertTrue(sql.contains("score"), sql);
        assertTrue(sql.contains("reply IS NULL"), sql);
        assertTrue(sql.contains("images"), sql);
        assertTrue(sql.contains("created_at"), sql);
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminPageOnlyRepliedUsesNotEmptyReply() {
        stubEmptyPage();
        CommentQuery query = new CommentQuery();
        query.setReplied(true);

        service.adminPage(1, 10, query);

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<Comment>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(commentMapper).selectPage(any(), captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertTrue(sql.contains("reply IS NOT NULL"), sql);
        assertTrue(sql.contains("<>"), sql);
        assertFalse(sql.contains("reply IS NULL"), sql);
    }

    // ------------------------------------------------------------------ 买家端筛选（M27）

    @Test
    @SuppressWarnings("unchecked")
    void mallPageNegativeFiltersLowScores() {
        stubEmptyPage();

        service.mallPage(200L, 1, 10, false, "Negative");

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<Comment>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(commentMapper).selectPage(any(), captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertTrue(sql.contains("score <="), sql);
        assertFalse(sql.contains("images"), sql);
    }

    @Test
    @SuppressWarnings("unchecked")
    void mallPagePositiveFiltersHighScores() {
        stubEmptyPage();

        service.mallPage(200L, 1, 10, false, "positive");

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<Comment>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(commentMapper).selectPage(any(), captor.capture());
        assertTrue(captor.getValue().getSqlSegment().contains("score >="));
    }

    @Test
    @SuppressWarnings("unchecked")
    void mallPageUnknownFilterFallsBackToAll() {
        stubEmptyPage();

        service.mallPage(200L, 1, 10, false, "bogus");

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<Comment>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(commentMapper).selectPage(any(), captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertFalse(sql.contains("score"), sql);
        assertFalse(sql.contains("images"), sql);
    }

    // ------------------------------------------------------------------ helpers

    /** 空分页：让 selectPage 返回 0 条，只关心 wrapper 拼出的条件。 */
    @SuppressWarnings("unchecked")
    private void stubEmptyPage() {
        when(commentMapper.selectPage(any(), any())).thenAnswer(inv -> inv.getArgument(0));
    }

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
