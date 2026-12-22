package com.yichen.mall.comment.service;

import com.yichen.mall.comment.dto.CommentRewardRuleRequest;
import com.yichen.mall.comment.entity.CommentRewardRule;
import com.yichen.mall.comment.mapper.CommentRewardRuleMapper;
import com.yichen.mall.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 评价奖励规则单测（M33）：钉住「只按有无图算、停用即 0、保存校验」三条口径。
 */
class CommentRewardRuleServiceTest {

    private CommentRewardRuleMapper ruleMapper;
    private CommentRewardRuleService service;

    @BeforeEach
    void setUp() {
        ruleMapper = mock(CommentRewardRuleMapper.class);
        service = new CommentRewardRuleService(ruleMapper);
    }

    private CommentRewardRule rule(Integer base, Integer image, int enabled) {
        CommentRewardRule rule = new CommentRewardRule();
        rule.setId(1L);
        rule.setName("评价有礼");
        rule.setBasePoints(base);
        rule.setImagePoints(image);
        rule.setSortNo(10);
        rule.setEnabled(enabled);
        return rule;
    }

    private CommentRewardRuleRequest request(Integer base, Integer image) {
        CommentRewardRuleRequest req = new CommentRewardRuleRequest();
        req.setName("评价有礼");
        req.setBasePoints(base);
        req.setImagePoints(image);
        return req;
    }

    @Test
    void rewardWithoutRuleIsZero() {
        when(ruleMapper.selectOne(any())).thenReturn(null);
        assertEquals(0, service.rewardOf(false));
        assertEquals(0, service.rewardOf(true));
    }

    @Test
    void rewardAddsImageBonusOnlyWhenWithImage() {
        when(ruleMapper.selectOne(any())).thenReturn(rule(10, 20, 1));
        assertEquals(10, service.rewardOf(false));
        assertEquals(30, service.rewardOf(true));
    }

    @Test
    void rewardTreatsNullPointsAsZero() {
        when(ruleMapper.selectOne(any())).thenReturn(rule(null, 15, 1));
        assertEquals(0, service.rewardOf(false));
        assertEquals(15, service.rewardOf(true));
    }

    @Test
    void mallViewIsDisabledWithoutRule() {
        when(ruleMapper.selectOne(any())).thenReturn(null);
        Map<String, Object> view = service.mallView();
        assertEquals(false, view.get("enabled"));
        assertEquals(0, view.get("basePoints"));
        assertEquals(0, view.get("maxPoints"));
        assertEquals("", view.get("text"));
    }

    @Test
    void mallViewTextCoversBothBonus() {
        when(ruleMapper.selectOne(any())).thenReturn(rule(10, 20, 1));
        Map<String, Object> view = service.mallView();
        assertEquals(true, view.get("enabled"));
        assertEquals(30, view.get("maxPoints"));
        assertEquals("评价可得 10 积分，带图再 +20", view.get("text"));
    }

    @Test
    void mallViewTextCoversTextOnly() {
        when(ruleMapper.selectOne(any())).thenReturn(rule(8, 0, 1));
        assertEquals("评价可得 8 积分", service.mallView().get("text"));
    }

    @Test
    void mallViewTextCoversImageOnly() {
        when(ruleMapper.selectOne(any())).thenReturn(rule(0, 12, 1));
        assertEquals("带图评价可得 12 积分", service.mallView().get("text"));
    }

    @Test
    void adminDetailIsNullWithoutRule() {
        when(ruleMapper.selectOne(any())).thenReturn(null);
        assertNull(service.adminDetail());
    }

    @Test
    void adminSaveCreatesWhenNoRule() {
        when(ruleMapper.selectOne(any())).thenReturn(null);

        service.adminSave(request(10, 20));

        ArgumentCaptor<CommentRewardRule> cap = ArgumentCaptor.forClass(CommentRewardRule.class);
        verify(ruleMapper).insert(cap.capture());
        assertEquals("评价有礼", cap.getValue().getName());
        assertEquals(10, cap.getValue().getBasePoints());
        assertEquals(20, cap.getValue().getImagePoints());
        assertEquals(1, cap.getValue().getEnabled());
        assertEquals(10, cap.getValue().getSortNo());
        verify(ruleMapper, never()).updateById(any(CommentRewardRule.class));
    }

    @Test
    void adminSaveUpdatesExistingRule() {
        CommentRewardRule existing = rule(10, 20, 1);
        when(ruleMapper.selectOne(any())).thenReturn(existing);

        CommentRewardRuleRequest req = request(5, 5);
        req.setEnabled(0);
        req.setSortNo(20);
        service.adminSave(req);

        verify(ruleMapper).updateById(existing);
        assertEquals(5, existing.getBasePoints());
        assertEquals(5, existing.getImagePoints());
        assertEquals(0, existing.getEnabled());
        assertEquals(20, existing.getSortNo());
        verify(ruleMapper, never()).insert(any(CommentRewardRule.class));
    }

    @Test
    void adminSaveRejectsBlankName() {
        CommentRewardRuleRequest req = request(10, 20);
        req.setName("   ");
        BizException ex = assertThrows(BizException.class, () -> service.adminSave(req));
        assertTrue(ex.getMessage().contains("规则名称"));
    }

    @Test
    void adminSaveRejectsBothZero() {
        BizException ex = assertThrows(BizException.class, () -> service.adminSave(request(0, 0)));
        assertEquals("奖励积分至少一项需大于 0", ex.getMessage());
    }

    @Test
    void adminSaveRejectsOutOfRangePoints() {
        BizException ex = assertThrows(BizException.class, () -> service.adminSave(request(10001, 0)));
        assertTrue(ex.getMessage().contains("0~10000"));
    }

    @Test
    void adminSaveRejectsNegativeSortNo() {
        CommentRewardRuleRequest req = request(10, 20);
        req.setSortNo(-1);
        BizException ex = assertThrows(BizException.class, () -> service.adminSave(req));
        assertTrue(ex.getMessage().contains("排序需在 0~9999"));
    }

    @Test
    void adminSaveDefaultsSortNoWhenMissing() {
        when(ruleMapper.selectOne(any())).thenReturn(null);
        service.adminSave(request(10, 20));
        ArgumentCaptor<CommentRewardRule> cap = ArgumentCaptor.forClass(CommentRewardRule.class);
        verify(ruleMapper).insert(cap.capture());
        assertEquals(10, cap.getValue().getSortNo());
    }

    @Test
    void adminSaveRejectsIllegalEnabled() {
        CommentRewardRuleRequest req = request(10, 20);
        req.setEnabled(9);
        BizException ex = assertThrows(BizException.class, () -> service.adminSave(req));
        assertEquals("启停状态不合法", ex.getMessage());
    }
}
