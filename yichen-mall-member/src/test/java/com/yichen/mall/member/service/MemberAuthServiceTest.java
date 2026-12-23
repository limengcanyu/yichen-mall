package com.yichen.mall.member.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.security.JwtUtil;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.framework.security.LoginAttemptLimiter;
import com.yichen.mall.framework.tenant.TenantDirectory;
import com.yichen.mall.member.dto.MemberLoginRequest;
import com.yichen.mall.member.dto.MemberLoginResponse;
import com.yichen.mall.member.dto.MemberRegisterRequest;
import com.yichen.mall.member.entity.Member;
import com.yichen.mall.member.mapper.MemberMapper;
import com.yichen.mall.trade.service.GuestDataMergeService;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 会员注册/登录/改密与游客资产回收。
 */
@ExtendWith(MockitoExtension.class)
class MemberAuthServiceTest {

    private static final String PHONE = "13800001111";
    private static final String PASSWORD = "pass123456";

    @Mock
    private MemberMapper memberMapper;
    @Mock
    private JwtUtil jwtUtil;
    @Mock
    private GuestDataMergeService guestDataMergeService;
    @Mock
    private LoginAttemptLimiter loginAttemptLimiter;
    @Mock
    private TenantDirectory tenantDirectory;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    private static final TenantDirectory.TenantInfo PLATFORM =
            new TenantDirectory.TenantInfo(0L, "plat", "易宸商城", 1, null);

    @BeforeEach
    void setUp() {
        lenient().when(tenantDirectory.requireEnabled(null)).thenReturn(PLATFORM);
    }

    @Test
    void registerRejectsExistingPhone() {
        when(memberMapper.selectOne(any())).thenReturn(member(1L, PASSWORD));

        BizException ex = assertThrows(BizException.class,
                () -> service().register(registerRequest(null)));

        assertTrue(ex.getMessage().contains("已注册"));
        verify(memberMapper, never()).insert(any(Member.class));
    }

    @Test
    void registerInsertsEncodedMemberAndDefaultsNickname() {
        when(memberMapper.selectOne(any())).thenReturn(null);
        when(jwtUtil.create(any(), anyString(), eq("MEMBER"), anyLong())).thenReturn("member-token");
        when(jwtUtil.getExpireMinutes()).thenReturn(120L);

        MemberLoginResponse response = service().register(registerRequest(null));

        assertEquals("member-token", response.getAccessToken());
        assertEquals(0, response.getMergedCartLines());
        assertEquals(0, response.getMergedOrders());
        ArgumentCaptor<Member> captor = ArgumentCaptor.forClass(Member.class);
        verify(memberMapper).insert(captor.capture());
        Member saved = captor.getValue();
        assertTrue(encoder.matches(PASSWORD, saved.getPassword()));
        assertEquals("易宸会员1111", saved.getNickname());
        assertEquals(1, saved.getStatus());
        assertEquals(0L, saved.getTenantId());
        verify(memberMapper).updateById(saved);
    }

    @Test
    void registerKeepsExplicitNickname() {
        when(memberMapper.selectOne(any())).thenReturn(null);
        when(jwtUtil.create(any(), anyString(), eq("MEMBER"), anyLong())).thenReturn("t");
        when(jwtUtil.getExpireMinutes()).thenReturn(120L);
        MemberRegisterRequest request = registerRequest(null);
        request.setNickname("  小易  ");

        service().register(request);

        ArgumentCaptor<Member> captor = ArgumentCaptor.forClass(Member.class);
        verify(memberMapper).insert(captor.capture());
        assertEquals("小易", captor.getValue().getNickname());
    }

    @Test
    void registerDuplicateKeyIsBusinessError() {
        when(memberMapper.selectOne(any())).thenReturn(null);
        when(memberMapper.insert(any(Member.class))).thenThrow(new DuplicateKeyException("uk_member_phone"));

        BizException ex = assertThrows(BizException.class,
                () -> service().register(registerRequest(null)));

        assertTrue(ex.getMessage().contains("已注册"));
    }

    @Test
    void registerWithGuestTokenMergesAssets() {
        when(memberMapper.selectOne(any())).thenReturn(null);
        when(jwtUtil.create(any(), anyString(), eq("MEMBER"), anyLong())).thenReturn("t");
        when(jwtUtil.getExpireMinutes()).thenReturn(120L);
        Claims claims = mock(Claims.class);
        when(claims.get("role")).thenReturn("GUEST");
        when(claims.getSubject()).thenReturn("-100");
        when(jwtUtil.parse("guest-token")).thenReturn(claims);
        when(guestDataMergeService.mergeInto(eq(-100L), any()))
                .thenReturn(new GuestDataMergeService.MergeResult(2, 3));

        MemberLoginResponse response = service().register(registerRequest("guest-token"));

        assertEquals(2, response.getMergedCartLines());
        assertEquals(3, response.getMergedOrders());
    }

    @Test
    void loginIssuesTokenAndTouchesLastLogin() {
        Member existing = member(1L, PASSWORD);
        when(memberMapper.selectOne(any())).thenReturn(existing);
        when(jwtUtil.create(1L, PHONE, "MEMBER", 0L)).thenReturn("member-token");
        when(jwtUtil.getExpireMinutes()).thenReturn(120L);

        MemberLoginResponse response = service().login(loginRequest(null), "127.0.0.1");

        assertEquals("member-token", response.getAccessToken());
        verify(loginAttemptLimiter).onSuccess("member", PHONE, "127.0.0.1");
        ArgumentCaptor<Member> captor = ArgumentCaptor.forClass(Member.class);
        verify(memberMapper).updateById(captor.capture());
        assertEquals(1L, captor.getValue().getId());
        assertNotNull(captor.getValue().getLastLoginAt());
    }

    @Test
    void registerIntoRequestedTenantStampsTenantId() {
        when(tenantDirectory.requireEnabled("shop02"))
                .thenReturn(new TenantDirectory.TenantInfo(2L, "shop02", "二号店", 1, null));
        when(memberMapper.selectOne(any())).thenReturn(null);
        when(jwtUtil.create(any(), anyString(), eq("MEMBER"), eq(2L))).thenReturn("shop02-token");
        when(jwtUtil.getExpireMinutes()).thenReturn(120L);
        MemberRegisterRequest request = registerRequest(null);
        request.setTenantCode("shop02");

        service().register(request);

        ArgumentCaptor<Member> captor = ArgumentCaptor.forClass(Member.class);
        verify(memberMapper).insert(captor.capture());
        assertEquals(2L, captor.getValue().getTenantId());
        verify(jwtUtil).create(any(), anyString(), eq("MEMBER"), eq(2L));
    }

    @Test
    void registerRejectsUnknownTenant() {
        when(tenantDirectory.requireEnabled("ghost-shop"))
                .thenThrow(new BizException(ResultCode.PARAM_ERROR.getCode(), "店铺不存在或已停用"));
        MemberRegisterRequest request = registerRequest(null);
        request.setTenantCode("ghost-shop");

        BizException ex = assertThrows(BizException.class, () -> service().register(request));

        assertTrue(ex.getMessage().contains("店铺不存在或已停用"));
        verify(memberMapper, never()).insert(any(Member.class));
    }

    @Test
    void loginWrongPasswordCountsFailure() {
        when(memberMapper.selectOne(any())).thenReturn(member(1L, PASSWORD));
        MemberLoginRequest request = loginRequest(null);
        request.setPassword("wrong-password");

        BizException ex = assertThrows(BizException.class,
                () -> service().login(request, "127.0.0.1"));

        assertEquals("手机号或密码错误", ex.getMessage());
        verify(loginAttemptLimiter).onFailure("member", PHONE, "127.0.0.1");
        verify(jwtUtil, never()).create(any(), anyString(), anyString(), anyLong());
    }

    @Test
    void loginDisabledMemberCountsFailure() {
        Member disabled = member(1L, PASSWORD);
        disabled.setStatus(0);
        when(memberMapper.selectOne(any())).thenReturn(disabled);

        assertThrows(BizException.class, () -> service().login(loginRequest(null), "127.0.0.1"));

        verify(loginAttemptLimiter).onFailure("member", PHONE, "127.0.0.1");
    }

    @Test
    void loginBlockedByLimiterSkipsDatabase() {
        doThrow(new BizException(429, "登录失败次数过多，请 15 分钟后再试"))
                .when(loginAttemptLimiter).checkAllowed("member", PHONE, "127.0.0.1");

        assertThrows(BizException.class, () -> service().login(loginRequest(null), "127.0.0.1"));

        verify(memberMapper, never()).selectOne(any());
    }

    @Test
    void changePasswordRejectsMissingMemberAndWrongOldPassword() {
        when(memberMapper.selectById(1L)).thenReturn(null);
        BizException missing = assertThrows(BizException.class,
                () -> service().changePassword(1L, PASSWORD, "newpass123"));
        assertTrue(missing.getMessage().contains("会员不存在"));

        when(memberMapper.selectById(1L)).thenReturn(member(1L, PASSWORD));
        BizException wrong = assertThrows(BizException.class,
                () -> service().changePassword(1L, "wrong", "newpass123"));
        assertEquals("原密码不正确", wrong.getMessage());
        verify(memberMapper, never()).updateById(any(Member.class));
    }

    @Test
    void changePasswordStoresNewHash() {
        when(memberMapper.selectById(1L)).thenReturn(member(1L, PASSWORD));

        service().changePassword(1L, PASSWORD, "newpass123");

        ArgumentCaptor<Member> captor = ArgumentCaptor.forClass(Member.class);
        verify(memberMapper).updateById(captor.capture());
        assertTrue(encoder.matches("newpass123", captor.getValue().getPassword()));
    }

    private MemberAuthService service() {
        return new MemberAuthService(memberMapper, jwtUtil, guestDataMergeService,
                loginAttemptLimiter, tenantDirectory);
    }

    private MemberRegisterRequest registerRequest(String guestToken) {
        MemberRegisterRequest request = new MemberRegisterRequest();
        request.setPhone(PHONE);
        request.setPassword(PASSWORD);
        request.setGuestToken(guestToken);
        return request;
    }

    private MemberLoginRequest loginRequest(String guestToken) {
        MemberLoginRequest request = new MemberLoginRequest();
        request.setPhone(PHONE);
        request.setPassword(PASSWORD);
        request.setGuestToken(guestToken);
        return request;
    }

    private Member member(Long id, String rawPassword) {
        Member member = new Member();
        member.setId(id);
        member.setPhone(PHONE);
        member.setPassword(encoder.encode(rawPassword));
        member.setNickname("小易");
        member.setStatus(1);
        return member;
    }
}
