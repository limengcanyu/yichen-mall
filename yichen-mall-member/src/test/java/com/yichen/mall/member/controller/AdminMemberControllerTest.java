package com.yichen.mall.member.controller;

import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.member.entity.Member;
import com.yichen.mall.member.mapper.MemberMapper;
import com.yichen.mall.trade.entity.MemberLevel;
import com.yichen.mall.trade.service.MemberLevelService;
import com.yichen.mall.trade.service.PointService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端会员：关键词与等级过滤的口径、分页归一化、等级回落默认名、详情组合与不存在报错。
 */
class AdminMemberControllerTest {

    private MemberMapper memberMapper;
    private MemberLevelService memberLevelService;
    private PointService pointService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        memberMapper = mock(MemberMapper.class);
        memberLevelService = mock(MemberLevelService.class);
        pointService = mock(PointService.class);
        mvc = MockMvcBuilders
                .standaloneSetup(new AdminMemberController(memberMapper, memberLevelService, pointService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private static MemberLevel level(String code, String name, long growthMin) {
        MemberLevel level = new MemberLevel();
        level.setCode(code);
        level.setName(name);
        level.setGrowthMin(growthMin);
        return level;
    }

    private static Map<String, Object> row(long growth) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", 7L);
        row.put("nickname", "小易");
        row.put("growth", growth);
        return row;
    }

    @Test
    void pageUsesFirstPageDefaultsAndDecoratesLevel() throws Exception {
        when(memberMapper.countMembers(isNull(), isNull(), isNull())).thenReturn(1L);
        when(memberMapper.pageMembers(isNull(), isNull(), isNull(), eq(20L), eq(0L)))
                .thenReturn(List.of(row(1200L)));
        when(memberLevelService.levelOf(1200L)).thenReturn(level("SILVER", "白银会员", 1000L));

        mvc.perform(get("/api/admin/members"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].levelCode").value("SILVER"))
                .andExpect(jsonPath("$.data.records[0].levelName").value("白银会员"));
    }

    @Test
    void pageClampsPageAndSize() throws Exception {
        when(memberMapper.countMembers(any(), any(), any())).thenReturn(0L);
        when(memberMapper.pageMembers(any(), any(), any(), anyLong(), anyLong())).thenReturn(List.of());

        mvc.perform(get("/api/admin/members").param("page", "0").param("size", "999"))
                .andExpect(status().isOk());

        verify(memberMapper).pageMembers(isNull(), isNull(), isNull(), eq(100L), eq(0L));
    }

    @Test
    void keywordIsTrimmedAndBlankFallsBackToNull() throws Exception {
        when(memberMapper.countMembers(any(), any(), any())).thenReturn(0L);
        when(memberMapper.pageMembers(any(), any(), any(), anyLong(), anyLong())).thenReturn(List.of());

        mvc.perform(get("/api/admin/members").param("keyword", "   "))
                .andExpect(status().isOk());

        verify(memberMapper).countMembers(isNull(), isNull(), isNull());
    }

    @Test
    void overlongKeywordIsRejected() throws Exception {
        mvc.perform(get("/api/admin/members").param("keyword", "x".repeat(33)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1000));

        verify(memberMapper, never()).countMembers(any(), any(), any());
    }

    @Test
    void levelCodeTranslatesToHalfOpenGrowthRange() throws Exception {
        List<MemberLevel> levels = new ArrayList<>(List.of(
                level("NORMAL", "普通会员", 0L),
                level("SILVER", "白银会员", 1000L),
                level("GOLD", "黄金会员", 5000L)));
        when(memberLevelService.enabledLevels()).thenReturn(levels);
        when(memberLevelService.nextLevelOf(1000L)).thenReturn(level("GOLD", "黄金会员", 5000L));
        when(memberMapper.countMembers(isNull(), eq(1000L), eq(5000L))).thenReturn(0L);
        when(memberMapper.pageMembers(isNull(), eq(1000L), eq(5000L), anyLong(), anyLong()))
                .thenReturn(List.of());

        mvc.perform(get("/api/admin/members").param("levelCode", " silver "))
                .andExpect(status().isOk());

        verify(memberMapper).countMembers(isNull(), eq(1000L), eq(5000L));
    }

    @Test
    void topLevelHasOpenUpperBound() throws Exception {
        when(memberLevelService.enabledLevels()).thenReturn(List.of(level("DIAMOND", "钻石会员", 20000L)));
        when(memberLevelService.nextLevelOf(20000L)).thenReturn(null);
        when(memberMapper.countMembers(any(), any(), any())).thenReturn(0L);
        when(memberMapper.pageMembers(any(), any(), any(), anyLong(), anyLong())).thenReturn(List.of());

        mvc.perform(get("/api/admin/members").param("levelCode", "DIAMOND"))
                .andExpect(status().isOk());

        verify(memberMapper).countMembers(isNull(), eq(20000L), isNull());
    }

    @Test
    void unknownOrDisabledLevelCodeIsRejected() throws Exception {
        when(memberLevelService.enabledLevels()).thenReturn(List.of(level("NORMAL", "普通会员", 0L)));

        mvc.perform(get("/api/admin/members").param("levelCode", "VIP"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1000));

        verify(memberMapper, never()).countMembers(any(), any(), any());
    }

    @Test
    void memberWithoutLevelFallsBackToDefaultName() throws Exception {
        when(memberMapper.countMembers(any(), any(), any())).thenReturn(1L);
        when(memberMapper.pageMembers(any(), any(), any(), anyLong(), anyLong()))
                .thenReturn(List.of(row(0L)));
        when(memberLevelService.levelOf(0L)).thenReturn(null);

        mvc.perform(get("/api/admin/members"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records[0].levelName").value("普通会员"));
    }

    @Test
    void detailWrapsProfilePointsAndRecentLogs() throws Exception {
        Member member = new Member();
        member.setId(7L);
        member.setPhone("13800138000");
        member.setNickname("小易");
        when(memberMapper.selectById(7L)).thenReturn(member);
        when(pointService.view(7L)).thenReturn(Map.of("points", 120, "growth", 1200));
        when(pointService.recentLogs(7L, 20)).thenReturn(List.of(Map.of("id", 1, "points", 10)));

        mvc.perform(get("/api/admin/members/7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.profile.id").value(7))
                .andExpect(jsonPath("$.data.profile.phone").value("138****8000"))
                .andExpect(jsonPath("$.data.points.points").value(120))
                .andExpect(jsonPath("$.data.logs[0].points").value(10));

        verify(pointService).recentLogs(7L, 20);
    }

    @Test
    void detailOfMissingMemberFails() throws Exception {
        when(memberMapper.selectById(9L)).thenReturn(null);

        mvc.perform(get("/api/admin/members/9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1000));

        verify(pointService, never()).view(anyLong());
        verify(pointService, never()).recentLogs(anyLong(), anyInt());
    }
}
