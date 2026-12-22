package com.yichen.mall.member.controller;

import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.member.entity.Member;
import com.yichen.mall.member.mapper.MemberMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 会员资料：读当前登录人、注销后报 401、昵称空白不落库、头像空串表示清空。
 */
class MemberControllerTest {

    private MemberMapper memberMapper;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        memberMapper = mock(MemberMapper.class);
        mvc = MockMvcBuilders.standaloneSetup(new MemberController(memberMapper))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
    }

    private static Member member(long id, String nickname) {
        Member member = new Member();
        member.setId(id);
        member.setPhone("13800138000");
        member.setNickname(nickname);
        member.setGender(1);
        return member;
    }

    @Test
    void profileReturnsCurrentMember() throws Exception {
        LoginContext.set(new LoginContext.LoginUser(5L, "13800138000", "MEMBER"));
        when(memberMapper.selectById(5L)).thenReturn(member(5L, "小易"));

        mvc.perform(get("/api/member/profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(5))
                .andExpect(jsonPath("$.data.phone").value("138****8000"))
                .andExpect(jsonPath("$.data.nickname").value("小易"));
    }

    @Test
    void profileOfDeletedMemberIsUnauthorized() throws Exception {
        LoginContext.set(new LoginContext.LoginUser(5L, "13800138000", "MEMBER"));
        when(memberMapper.selectById(5L)).thenReturn(null);

        mvc.perform(get("/api/member/profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void updateProfileTrimsNicknameAndPassesThroughAvatarAndGender() throws Exception {
        LoginContext.set(new LoginContext.LoginUser(5L, "13800138000", "MEMBER"));
        when(memberMapper.selectById(5L)).thenReturn(member(5L, "新昵称"));

        mvc.perform(put("/api/member/profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"  新昵称  \",\"avatar\":\"\",\"gender\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("新昵称"));

        ArgumentCaptor<Member> captor = ArgumentCaptor.forClass(Member.class);
        verify(memberMapper).updateById(captor.capture());
        Member update = captor.getValue();
        assertEquals("新昵称", update.getNickname());
        assertEquals("", update.getAvatar());
        assertEquals(2, update.getGender());
        assertEquals(5L, update.getId());
    }

    @Test
    void blankNicknameAndAbsentAvatarAreNotWritten() throws Exception {
        LoginContext.set(new LoginContext.LoginUser(5L, "13800138000", "MEMBER"));
        when(memberMapper.selectById(5L)).thenReturn(member(5L, "小易"));

        mvc.perform(put("/api/member/profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"   \"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<Member> captor = ArgumentCaptor.forClass(Member.class);
        verify(memberMapper).updateById(captor.capture());
        assertNull(captor.getValue().getNickname());
        assertNull(captor.getValue().getAvatar());
        assertNull(captor.getValue().getGender());
    }

    @Test
    void overlongNicknameFailsValidation() throws Exception {
        LoginContext.set(new LoginContext.LoginUser(5L, "13800138000", "MEMBER"));

        mvc.perform(put("/api/member/profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"" + "长".repeat(33) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(memberMapper, never()).updateById(any(Member.class));
    }
}
