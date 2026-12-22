package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.SignInRuleRequest;
import com.yichen.mall.trade.entity.MemberSignIn;
import com.yichen.mall.trade.entity.SignInRule;
import com.yichen.mall.trade.mapper.MemberSignInMapper;
import com.yichen.mall.trade.mapper.SignInRuleMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 会员签到单测（M34）：钉住「一天一行、连签只认昨天、满周期才发额外、停用即拒、发放失败收敛快照」五条口径。
 */
class SignInServiceTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final long USER = 7L;

    private SignInRuleMapper ruleMapper;
    private MemberSignInMapper signInMapper;
    private PointService pointService;
    private SignInService service;

    private final LocalDate today = LocalDate.now(ZONE);

    @BeforeEach
    void setUp() {
        ruleMapper = mock(SignInRuleMapper.class);
        signInMapper = mock(MemberSignInMapper.class);
        pointService = mock(PointService.class);
        service = new SignInService(ruleMapper, signInMapper, pointService, "Asia/Shanghai");
        // 真实 MyBatis-Plus 会把自增主键回填到实体上，mock 里手动补，供「发放失败收敛快照」用例断言
        doAnswer(invocation -> {
            MemberSignIn saved = invocation.getArgument(0);
            saved.setId(99L);
            return 1;
        }).when(signInMapper).insert(any(MemberSignIn.class));
    }

    private SignInRule rule(Integer base, Integer cycleDays, Integer bonus, int enabled) {
        SignInRule rule = new SignInRule();
        rule.setId(1L);
        rule.setName("每日签到");
        rule.setBasePoints(base);
        rule.setCycleDays(cycleDays);
        rule.setCycleBonus(bonus);
        rule.setSortNo(10);
        rule.setEnabled(enabled);
        return rule;
    }

    private MemberSignIn record(LocalDate date, int continuous, int reward) {
        MemberSignIn record = new MemberSignIn();
        record.setId(99L);
        record.setMemberId(USER);
        record.setSignDate(date);
        record.setContinuousDays(continuous);
        record.setBasePoints(5);
        record.setBonusPoints(reward - 5);
        record.setRewardPoints(reward);
        return record;
    }

    private SignInRuleRequest request(Integer base, Integer cycleDays, Integer bonus) {
        SignInRuleRequest req = new SignInRuleRequest();
        req.setName("每日签到");
        req.setBasePoints(base);
        req.setCycleDays(cycleDays);
        req.setCycleBonus(bonus);
        return req;
    }

    @Test
    void mallViewDisablesAllWhenNoRule() {
        when(ruleMapper.selectOne(any())).thenReturn(null);
        Map<String, Object> view = service.mallView();
        assertEquals(false, view.get("enabled"));
        assertEquals(0, view.get("basePoints"));
        assertEquals(0, view.get("maxDailyPoints"));
        assertEquals("", view.get("text"));
    }

    @Test
    void mallViewTextCoversThreeForms() {
        when(ruleMapper.selectOne(any())).thenReturn(rule(5, 7, 20, 1));
        assertEquals("每天签到 +5 积分，连签 7 天再 +20", service.mallView().get("text"));
        assertEquals("每天签到 +5 积分", service.textOf(5, 7, 0));
        assertEquals("连签 7 天可得 20 积分", service.textOf(0, 7, 20));
        assertEquals("", service.textOf(0, 7, 0));
    }

    @Test
    void nextBonusDaysCountsDownInsideCycle() {
        SignInRule rule = rule(5, 7, 20, 1);
        assertEquals(4, service.nextBonusDays(3, rule));
        assertEquals(7, service.nextBonusDays(7, rule));
        assertEquals(6, service.nextBonusDays(1, rule));
        assertEquals(0, service.nextBonusDays(3, rule(5, 7, 0, 1)));
        assertEquals(0, service.nextBonusDays(3, null));
    }

    @Test
    void signFirstTimeGrantsBasePoints() {
        when(ruleMapper.selectOne(any())).thenReturn(rule(5, 7, 20, 1));
        when(signInMapper.selectByDate(USER, today.minusDays(1))).thenReturn(null);
        when(signInMapper.countByMember(USER)).thenReturn(1L);
        when(pointService.grantSignInReward(eq(USER), eq(5), anyString())).thenReturn(5);

        Map<String, Object> view = service.sign(USER);

        ArgumentCaptor<MemberSignIn> captor = ArgumentCaptor.forClass(MemberSignIn.class);
        verify(signInMapper).insert(captor.capture());
        MemberSignIn saved = captor.getValue();
        assertEquals(today, saved.getSignDate());
        assertEquals(1, saved.getContinuousDays());
        assertEquals(5, saved.getBasePoints());
        assertEquals(0, saved.getBonusPoints());
        assertEquals(5, saved.getRewardPoints());
        assertEquals(5, view.get("points"));
        assertEquals(1, view.get("continuousDays"));
        assertEquals(6, view.get("nextBonusDays"));
        assertEquals(1L, view.get("totalDays"));
        verify(signInMapper, never()).clearRewardPoints(anyLong());
    }

    @Test
    void signContinuousDaysFollowsYesterdaySnapshot() {
        when(ruleMapper.selectOne(any())).thenReturn(rule(5, 7, 20, 1));
        when(signInMapper.selectByDate(USER, today.minusDays(1))).thenReturn(record(today.minusDays(1), 2, 5));
        when(pointService.grantSignInReward(eq(USER), eq(5), anyString())).thenReturn(5);

        Map<String, Object> view = service.sign(USER);

        assertEquals(3, view.get("continuousDays"));
        ArgumentCaptor<MemberSignIn> captor = ArgumentCaptor.forClass(MemberSignIn.class);
        verify(signInMapper).insert(captor.capture());
        assertEquals(3, captor.getValue().getContinuousDays());
    }

    @Test
    void signCycleDayGrantsBonus() {
        when(ruleMapper.selectOne(any())).thenReturn(rule(5, 7, 20, 1));
        when(signInMapper.selectByDate(USER, today.minusDays(1))).thenReturn(record(today.minusDays(1), 6, 5));
        when(pointService.grantSignInReward(eq(USER), eq(25), anyString())).thenReturn(25);

        Map<String, Object> view = service.sign(USER);

        assertEquals(7, view.get("continuousDays"));
        assertEquals(20, view.get("bonusPoints"));
        assertEquals(25, view.get("points"));
        assertEquals(7, view.get("nextBonusDays"));
        ArgumentCaptor<MemberSignIn> captor = ArgumentCaptor.forClass(MemberSignIn.class);
        verify(signInMapper).insert(captor.capture());
        assertEquals(20, captor.getValue().getBonusPoints());
        assertEquals(25, captor.getValue().getRewardPoints());
    }

    @Test
    void signAfterCycleGrantsBaseOnly() {
        when(ruleMapper.selectOne(any())).thenReturn(rule(5, 7, 20, 1));
        when(signInMapper.selectByDate(USER, today.minusDays(1))).thenReturn(record(today.minusDays(1), 7, 25));
        when(pointService.grantSignInReward(eq(USER), eq(5), anyString())).thenReturn(5);

        Map<String, Object> view = service.sign(USER);

        assertEquals(8, view.get("continuousDays"));
        assertEquals(0, view.get("bonusPoints"));
        assertEquals(5, view.get("points"));
        assertEquals(6, view.get("nextBonusDays"));
    }

    @Test
    void signDuplicateThrows() {
        when(ruleMapper.selectOne(any())).thenReturn(rule(5, 7, 20, 1));
        doThrow(new DuplicateKeyException("dup")).when(signInMapper).insert(any(MemberSignIn.class));

        BizException error = assertThrows(BizException.class, () -> service.sign(USER));

        assertEquals("今天已经签到过了", error.getMessage());
        verify(pointService, never()).grantSignInReward(anyLong(), anyInt(), anyString());
    }

    @Test
    void signRejectsWhenRuleDisabled() {
        when(ruleMapper.selectOne(any())).thenReturn(null);

        BizException error = assertThrows(BizException.class, () -> service.sign(USER));

        assertEquals("签到活动已关闭", error.getMessage());
        verify(signInMapper, never()).insert(any(MemberSignIn.class));
    }

    @Test
    void signClearsSnapshotWhenGrantFails() {
        when(ruleMapper.selectOne(any())).thenReturn(rule(5, 7, 20, 1));
        when(pointService.grantSignInReward(eq(USER), eq(5), anyString())).thenReturn(0);

        Map<String, Object> view = service.sign(USER);

        assertEquals(0, view.get("points"));
        verify(signInMapper).clearRewardPoints(99L);
    }

    @Test
    void memberViewUsesYesterdayWhenTodayUnsigned() {
        when(ruleMapper.selectOne(any())).thenReturn(rule(5, 7, 20, 1));
        when(signInMapper.selectByDate(USER, today)).thenReturn(null);
        when(signInMapper.selectByDate(USER, today.minusDays(1))).thenReturn(record(today.minusDays(1), 3, 5));
        when(signInMapper.countByMember(USER)).thenReturn(5L);

        Map<String, Object> view = service.memberView(USER);

        assertEquals(false, view.get("todaySigned"));
        assertEquals(3, view.get("continuousDays"));
        assertEquals(5, view.get("nextPoints"));
        assertEquals(3, view.get("nextBonusDays"));
        assertEquals(5L, view.get("totalDays"));
        assertEquals(0, view.get("todayPoints"));
    }

    @Test
    void memberViewReturnsMonthDatesWhenSigned() {
        when(ruleMapper.selectOne(any())).thenReturn(rule(5, 7, 20, 1));
        when(signInMapper.selectByDate(USER, today)).thenReturn(record(today, 4, 5));
        when(signInMapper.selectByDate(USER, today.minusDays(1))).thenReturn(record(today.minusDays(1), 3, 5));
        when(signInMapper.selectDates(eq(USER), any(), any()))
                .thenReturn(List.of(today.minusDays(2), today.minusDays(1), today));

        Map<String, Object> view = service.memberView(USER);

        assertEquals(true, view.get("todaySigned"));
        assertEquals(4, view.get("continuousDays"));
        assertEquals(3, view.get("monthSignedCount"));
        assertEquals(List.of(today.minusDays(2).toString(), today.minusDays(1).toString(), today.toString()),
                view.get("monthDates"));
        assertEquals(5, view.get("nextPoints"));
        assertEquals(3, view.get("nextBonusDays"));
    }

    @Test
    void signRejectsGuests() {
        assertThrows(BizException.class, () -> service.sign(0L));
        assertThrows(BizException.class, () -> service.memberView(null));
    }

    @Test
    void adminSaveRejectsBothZero() {
        BizException error = assertThrows(BizException.class,
                () -> service.adminSave(request(0, 7, 0)));
        assertEquals("签到奖励至少一项需大于 0", error.getMessage());
    }

    @Test
    void adminSaveRejectsBadCycleDays() {
        assertEquals("连签周期需在 1~30 天之间",
                assertThrows(BizException.class, () -> service.adminSave(request(5, 0, 20))).getMessage());
        assertEquals("连签周期需在 1~30 天之间",
                assertThrows(BizException.class, () -> service.adminSave(request(5, 31, 20))).getMessage());
    }

    @Test
    void adminSaveRejectsBadSortNoAndName() {
        SignInRuleRequest req = request(5, 7, 20);
        req.setSortNo(10000);
        assertEquals("排序需在 0~9999 之间",
                assertThrows(BizException.class, () -> service.adminSave(req)).getMessage());

        SignInRuleRequest blank = request(5, 7, 20);
        blank.setName("  ");
        assertEquals("规则名称需 1~32 字",
                assertThrows(BizException.class, () -> service.adminSave(blank)).getMessage());
    }

    @Test
    void adminSaveCreatesRuleWhenEmpty() {
        // 第一次 selectOne 是「有没有记录」，第二次是保存后回读 adminDetail
        when(ruleMapper.selectOne(any())).thenReturn(null, rule(6, 5, 30, 1));
        when(signInMapper.countByDate(any())).thenReturn(3L);

        Map<String, Object> view = service.adminSave(request(6, 5, 30));

        ArgumentCaptor<SignInRule> captor = ArgumentCaptor.forClass(SignInRule.class);
        verify(ruleMapper).insert(captor.capture());
        SignInRule saved = captor.getValue();
        assertEquals(6, saved.getBasePoints());
        assertEquals(5, saved.getCycleDays());
        assertEquals(30, saved.getCycleBonus());
        assertEquals(1, saved.getEnabled());
        assertEquals(10, saved.getSortNo());
        assertEquals(3L, view.get("todayCount"));
        assertEquals(36, view.get("maxDailyPoints"));
        assertEquals("每天签到 +6 积分，连签 5 天再 +30", view.get("previewText"));
        assertTrue(saved.getTenantId() != null && saved.getTenantId() == 0L);
    }
}
