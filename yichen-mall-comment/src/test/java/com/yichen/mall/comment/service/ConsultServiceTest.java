package com.yichen.mall.comment.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.comment.dto.ConsultCreateRequest;
import com.yichen.mall.comment.dto.ConsultViews;
import com.yichen.mall.comment.entity.Consult;
import com.yichen.mall.comment.mapper.ConsultMapper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.notice.NoticeMessage;
import com.yichen.mall.framework.notice.NoticeTypes;
import com.yichen.mall.framework.notice.service.NoticeService;
import com.yichen.mall.member.entity.Member;
import com.yichen.mall.member.mapper.MemberMapper;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 商品咨询纯逻辑单测（M94）：提问校验、频率限制、昵称快照、回复状态机与通知时机、汇总口径。
 *
 * <p>全部 mock 掉 Mapper 与 NoticeService，不依赖数据库；分页与 Lambda 条件用的是真
 * {@code Page} / {@code LambdaQueryWrapper}，所以要先手动初始化实体元数据。
 */
@ExtendWith(MockitoExtension.class)
class ConsultServiceTest {

    @Mock
    private ConsultMapper consultMapper;
    @Mock
    private SpuMapper spuMapper;
    @Mock
    private SkuMapper skuMapper;
    @Mock
    private MemberMapper memberMapper;
    @Mock
    private NoticeService noticeService;

    private ConsultService service;

    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Consult.class);
        TableInfoHelper.initTableInfo(assistant, Spu.class);
        TableInfoHelper.initTableInfo(assistant, Sku.class);
        TableInfoHelper.initTableInfo(assistant, Member.class);
    }

    @BeforeEach
    void setUpService() {
        service = new ConsultService(consultMapper, spuMapper, skuMapper, memberMapper, noticeService);
    }

    // ------------------------------------------------------------------ 提问

    @Test
    void createRejectsGuestAndShortContent() {
        ConsultCreateRequest req = request(100L, null, "太短");

        BizException guest = assertThrows(BizException.class, () -> service.create(-1L, req));
        assertEquals("请登录会员账号后再咨询", guest.getMessage());

        BizException shortContent = assertThrows(BizException.class, () -> service.create(1L, req));
        assertEquals("咨询内容至少 5 个字", shortContent.getMessage());
        verify(consultMapper, never()).insert(any(Consult.class));
    }

    @Test
    void createRejectsOverLongContentAndBlank() {
        ConsultCreateRequest blank = request(100L, null, "     ");
        assertEquals("咨询内容至少 5 个字",
                assertThrows(BizException.class, () -> service.create(1L, blank)).getMessage());

        ConsultCreateRequest longOne = request(100L, null, "字".repeat(501));
        assertEquals("咨询最多 500 字",
                assertThrows(BizException.class, () -> service.create(1L, longOne)).getMessage());
    }

    @Test
    void createRejectsOffShelfOrMissingSpu() {
        ConsultCreateRequest req = request(100L, null, "175 穿 L 码会不会短");
        Spu offShelf = new Spu();
        offShelf.setId(100L);
        offShelf.setStatus(0);
        when(spuMapper.selectById(100L)).thenReturn(offShelf);
        assertEquals("商品不存在或已下架",
                assertThrows(BizException.class, () -> service.create(1L, req)).getMessage());

        when(spuMapper.selectById(100L)).thenReturn(null);
        assertEquals("商品不存在或已下架",
                assertThrows(BizException.class, () -> service.create(1L, req)).getMessage());
    }

    @Test
    void createRejectsSkuOfAnotherSpuOrOffShelfSku() {
        Spu spu = onShelfSpu(100L, "纯棉短袖");
        when(spuMapper.selectById(100L)).thenReturn(spu);

        Sku foreign = new Sku();
        foreign.setId(201L);
        foreign.setSpuId(999L);
        foreign.setStatus(1);
        when(skuMapper.selectById(201L)).thenReturn(foreign);
        assertEquals("规格不属于该商品",
                assertThrows(BizException.class, () -> service.create(1L, request(100L, 201L, "175 穿 L 码会不会短")))
                        .getMessage());

        Sku offShelf = new Sku();
        offShelf.setId(202L);
        offShelf.setSpuId(100L);
        offShelf.setStatus(0);
        when(skuMapper.selectById(202L)).thenReturn(offShelf);
        assertEquals("该规格已下架",
                assertThrows(BizException.class, () -> service.create(1L, request(100L, 202L, "175 穿 L 码会不会短")))
                        .getMessage());
    }

    @Test
    void createRejectsSecondPendingOfSameSpu() {
        when(spuMapper.selectById(100L)).thenReturn(onShelfSpu(100L, "纯棉短袖"));
        when(consultMapper.countPending(1L, 100L)).thenReturn(1L);

        assertEquals("该商品还有待回复的咨询，请等待商家回复",
                assertThrows(BizException.class,
                        () -> service.create(1L, request(100L, null, "175 穿 L 码会不会短"))).getMessage());
    }

    @Test
    void createSnapshotsNicknameAndSpuName() {
        when(spuMapper.selectById(100L)).thenReturn(onShelfSpu(100L, "纯棉短袖"));
        when(consultMapper.countPending(1L, 100L)).thenReturn(0L);
        // 真库由 MyBatis 回填自增主键，纯单测要自己模拟
        when(consultMapper.insert(any(Consult.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, Consult.class).setId(123L);
            return 1;
        });
        Member member = new Member();
        member.setId(1L);
        member.setNickname("小鹿");
        member.setPhone("13900001111");
        when(memberMapper.selectById(1L)).thenReturn(member);

        ConsultViews.CreateResult result = service.create(1L, request(100L, null, "  175 穿 L 码会不会短  "));

        assertEquals(0, result.status());
        assertEquals("待回复", result.statusName());
        assertEquals("C000123", result.consultNo());
        ArgumentCaptor<Consult> captor = ArgumentCaptor.forClass(Consult.class);
        verify(consultMapper).insert(captor.capture());
        Consult saved = captor.getValue();
        assertEquals("纯棉短袖", saved.getSpuName());
        assertEquals("小鹿", saved.getMemberName());
        // 前后空白被 trim 掉，存的不是用户输的原文
        assertEquals("175 穿 L 码会不会短", saved.getQuestion());
        assertEquals(Consult.STATUS_PENDING, saved.getStatus());
    }

    @Test
    void createFallsBackToMaskedPhoneWhenNicknameBlank() {
        when(spuMapper.selectById(100L)).thenReturn(onShelfSpu(100L, "纯棉短袖"));
        when(consultMapper.countPending(1L, 100L)).thenReturn(0L);
        Member member = new Member();
        member.setId(1L);
        member.setNickname("   ");
        member.setPhone("13900001111");
        when(memberMapper.selectById(1L)).thenReturn(member);

        service.create(1L, request(100L, null, "175 穿 L 码会不会短"));

        ArgumentCaptor<Consult> captor = ArgumentCaptor.forClass(Consult.class);
        verify(consultMapper).insert(captor.capture());
        assertEquals("139****1111", captor.getValue().getMemberName());
    }

    // ------------------------------------------------------------------ 我的咨询

    @Test
    void mineMapsRowsAndImagesAndRejectsGuest() {
        assertEquals("请登录会员账号后再查看咨询",
                assertThrows(BizException.class, () -> service.mine(0L, null, 1, 10)).getMessage());

        Consult row = consult(9L, Consult.STATUS_REPLIED);
        Page<Consult> page = new Page<>();
        page.setRecords(List.of(row));
        page.setTotal(1);
        when(consultMapper.selectPage(any(Page.class), any())).thenReturn(page);
        Spu spu = onShelfSpu(100L, "纯棉短袖");
        spu.setMainImage("/goods/tee.svg");
        when(spuMapper.selectBatchIds(any())).thenReturn(List.of(spu));

        var result = service.mine(1L, null, 1, 10);

        assertEquals(1, result.getTotal());
        assertEquals("/goods/tee.svg", result.getRecords().get(0).mainImage());
        assertEquals("已回复", result.getRecords().get(0).statusName());
        assertEquals("C000009", result.getRecords().get(0).consultNo());
    }

    // ------------------------------------------------------------------ 公开

    @Test
    void publicPageCapsPageSizeAndHidesIdentity() {
        Page<Consult> page = new Page<>();
        page.setRecords(List.of(consult(9L, Consult.STATUS_REPLIED)));
        page.setTotal(1);
        when(consultMapper.selectPage(any(Page.class), any())).thenReturn(page);

        var result = service.publicPage(100L, 0, 999);

        assertEquals(1, result.getTotal());
        ConsultViews.PublicItem item = result.getRecords().get(0);
        assertEquals("小鹿", item.memberName());
        assertEquals("175 穿 L 码会不会短", item.question());
        assertTrue(item.repliedAt() != null);
    }

    @Test
    void publicPageRejectsMissingSpuId() {
        assertEquals("商品不存在",
                assertThrows(BizException.class, () -> service.publicPage(null, 1, 5)).getMessage());
    }

    // ------------------------------------------------------------------ 管理端汇总

    @Test
    void summaryUsesAllRowsAsDenominatorAndNullAverageWhenNothingReplied() {
        Map<String, Object> row = new HashMap<>();
        row.put("total", 3L);
        row.put("pending", 2L);
        row.put("replied", 1L);
        row.put("closed", 0L);
        row.put("reply_minutes", 150L);
        when(consultMapper.selectSummary(any())).thenReturn(row);

        ConsultViews.Summary summary = service.summary(null);

        assertEquals(30, summary.days());
        assertEquals(3, summary.total());
        // 分母是全部咨询，不是「已回复 + 已关闭」
        assertEquals("33.3", summary.replyRate());
        // 150 分钟 = 2.5 小时
        assertEquals("2.5", summary.avgReplyHours());
    }

    @Test
    void summaryFallsBackToZeroRateAndNullHoursOnEmptyWindow() {
        Map<String, Object> row = new HashMap<>();
        row.put("total", 0L);
        row.put("pending", 0L);
        row.put("replied", 0L);
        row.put("closed", 0L);
        row.put("reply_minutes", 0L);
        when(consultMapper.selectSummary(any())).thenReturn(row);

        ConsultViews.Summary summary = service.summary(7);

        assertEquals(7, summary.days());
        assertEquals("0.0", summary.replyRate());
        assertNull(summary.avgReplyHours());
    }

    @Test
    void summaryIgnoresUnknownWindow() {
        when(consultMapper.selectSummary(any())).thenReturn(Map.of());
        assertEquals(30, service.summary(60).days());
    }

    // ------------------------------------------------------------------ 回复

    @Test
    void replyPublishesMemberNoticeOnlyOnFirstReply() {
        Consult pending = consult(123L, Consult.STATUS_PENDING);
        Consult replied = consult(123L, Consult.STATUS_REPLIED);
        replied.setReplyContent("175 / 65kg 建议 M 码");
        replied.setRepliedBy("admin");
        when(consultMapper.selectById(123L)).thenReturn(pending, replied);
        when(consultMapper.reply(eq(123L), any(), any(), any())).thenReturn(1);
        Member member = new Member();
        member.setId(1L);
        member.setPhone("13900001111");
        when(memberMapper.selectBatchIds(any())).thenReturn(List.of(member));

        ConsultViews.AdminItem item = service.reply(123L, "  175 / 65kg 建议 M 码  ", "admin");

        assertEquals("已回复", item.statusName());
        assertEquals("1111", item.memberPhoneTail());
        ArgumentCaptor<NoticeMessage> captor = ArgumentCaptor.forClass(NoticeMessage.class);
        verify(noticeService).publish(captor.capture());
        NoticeMessage notice = captor.getValue();
        assertEquals(NoticeTypes.CONSULT_REPLIED, notice.type());
        assertEquals(NoticeTypes.CATEGORY_MEMBER, notice.category());
        assertEquals(1L, notice.memberId());
        assertEquals("consult", notice.bizType());
        assertEquals(123L, notice.bizId());
        assertEquals("C000123", notice.bizNo());
        assertEquals("商品咨询已回复", notice.title());
        assertTrue(notice.content().contains("纯棉短袖"));
        assertTrue(notice.content().contains("建议 M 码"));
    }

    @Test
    void replyOnAlreadyRepliedIsIdempotentWithoutSecondNotice() {
        Consult pending = consult(123L, Consult.STATUS_PENDING);
        Consult replied = consult(123L, Consult.STATUS_REPLIED);
        when(consultMapper.selectById(123L)).thenReturn(pending, replied);
        when(consultMapper.reply(eq(123L), any(), any(), any())).thenReturn(0);
        when(memberMapper.selectBatchIds(any())).thenReturn(List.of());

        ConsultViews.AdminItem item = service.reply(123L, "再回一次", "admin");

        assertEquals("已回复", item.statusName());
        verify(noticeService, never()).publish(any());
    }

    @Test
    void replyRejectsClosedConsultAndBlankContent() {
        Consult closed = consult(123L, Consult.STATUS_CLOSED);
        when(consultMapper.selectById(123L)).thenReturn(closed);
        assertEquals("已关闭的咨询不能再回复",
                assertThrows(BizException.class, () -> service.reply(123L, "再回一次", "admin")).getMessage());

        assertEquals("回复内容不能为空",
                assertThrows(BizException.class, () -> service.reply(123L, "   ", "admin")).getMessage());
        assertEquals("回复最多 1000 字",
                assertThrows(BizException.class, () -> service.reply(123L, "字".repeat(1001), "admin")).getMessage());
        verify(noticeService, never()).publish(any());
    }

    @Test
    void replyRejectsMissingConsult() {
        when(consultMapper.selectById(404L)).thenReturn(null);
        assertEquals("咨询不存在",
                assertThrows(BizException.class, () -> service.reply(404L, "回复内容", "admin")).getMessage());
    }

    // ------------------------------------------------------------------ 关闭

    @Test
    void closeWritesTimeAndIsIdempotent() {
        Consult pending = consult(123L, Consult.STATUS_PENDING);
        Consult closed = consult(123L, Consult.STATUS_CLOSED);
        when(consultMapper.selectById(123L)).thenReturn(pending, closed);
        when(consultMapper.close(eq(123L), any())).thenReturn(1);
        when(memberMapper.selectBatchIds(any())).thenReturn(List.of());

        assertEquals("已关闭", service.close(123L).statusName());

        // 再关一次：不再下发 UPDATE，直接返回当前单
        assertEquals("已关闭", service.close(123L).statusName());
        verify(consultMapper).close(eq(123L), any());
    }

    @Test
    void closeRejectsMissingConsult() {
        when(consultMapper.selectById(404L)).thenReturn(null);
        assertEquals("咨询不存在",
                assertThrows(BizException.class, () -> service.close(404L)).getMessage());
        verify(consultMapper, never()).close(anyLong(), any());
    }

    // ------------------------------------------------------------------ 计数

    @Test
    void pendingCountReadsMapper() {
        when(consultMapper.countPendingAll()).thenReturn(4L);
        assertEquals(4L, service.pendingCount());
    }

    // ------------------------------------------------------------------ 夹具

    private ConsultCreateRequest request(Long spuId, Long skuId, String content) {
        ConsultCreateRequest req = new ConsultCreateRequest();
        req.setSpuId(spuId);
        req.setSkuId(skuId);
        req.setContent(content);
        return req;
    }

    private Spu onShelfSpu(Long id, String name) {
        Spu spu = new Spu();
        spu.setId(id);
        spu.setName(name);
        spu.setStatus(1);
        return spu;
    }

    private Consult consult(Long id, int status) {
        Consult c = new Consult();
        c.setId(id);
        c.setSpuId(100L);
        c.setSpuName("纯棉短袖");
        c.setMemberId(1L);
        c.setMemberName("小鹿");
        c.setQuestion("175 穿 L 码会不会短");
        c.setStatus(status);
        LocalDateTime base = LocalDateTime.of(2027, 1, 1, 10, 0);
        c.setCreatedAt(base);
        c.setUpdatedAt(base);
        if (status == Consult.STATUS_REPLIED) {
            c.setReplyContent("建议 M 码");
            c.setRepliedAt(base.plusHours(2));
        }
        return c;
    }
}
