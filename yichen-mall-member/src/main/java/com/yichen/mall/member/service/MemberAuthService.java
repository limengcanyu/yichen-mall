package com.yichen.mall.member.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.security.JwtUtil;
import com.yichen.mall.framework.security.LoginAttemptLimiter;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.framework.tenant.TenantDirectory;
import com.yichen.mall.member.dto.MemberInfo;
import com.yichen.mall.member.dto.MemberLoginRequest;
import com.yichen.mall.member.dto.MemberLoginResponse;
import com.yichen.mall.member.dto.MemberRegisterRequest;
import com.yichen.mall.member.entity.Member;
import com.yichen.mall.member.mapper.MemberMapper;
import com.yichen.mall.trade.service.GuestDataMergeService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 会员注册/登录与密码管理。
 *
 * <p>注册与登录都可携带当前游客令牌，成功后自动回收该游客的购物车与历史订单，
 * 让用户「注册前加的商品」不会因为切换身份而消失。
 */
@Service
public class MemberAuthService {

    private static final String ROLE_MEMBER = "MEMBER";
    private static final String ROLE_GUEST = "GUEST";
    private static final String LOGIN_SCOPE = "member";

    private final MemberMapper memberMapper;
    private final JwtUtil jwtUtil;
    private final GuestDataMergeService guestDataMergeService;
    private final LoginAttemptLimiter loginAttemptLimiter;
    private final TenantDirectory tenantDirectory;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public MemberAuthService(MemberMapper memberMapper, JwtUtil jwtUtil,
                             GuestDataMergeService guestDataMergeService,
                             LoginAttemptLimiter loginAttemptLimiter,
                             TenantDirectory tenantDirectory) {
        this.memberMapper = memberMapper;
        this.jwtUtil = jwtUtil;
        this.guestDataMergeService = guestDataMergeService;
        this.loginAttemptLimiter = loginAttemptLimiter;
        this.tenantDirectory = tenantDirectory;
    }

    @Transactional(rollbackFor = Exception.class)
    public MemberLoginResponse register(MemberRegisterRequest request) {
        // 手机号按 (phone, tenant_id) 唯一：同一手机号可在不同店铺各注册一次
        TenantDirectory.TenantInfo tenant = tenantDirectory.requireEnabled(request.getTenantCode());
        return TenantContext.call(tenant.id(), () -> doRegister(request));
    }

    private MemberLoginResponse doRegister(MemberRegisterRequest request) {
        if (findByPhone(request.getPhone()) != null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "该手机号已注册，请直接登录");
        }
        Member member = new Member();
        member.setPhone(request.getPhone());
        member.setPassword(passwordEncoder.encode(request.getPassword()));
        member.setNickname(defaultNickname(request.getNickname(), request.getPhone()));
        member.setGender(0);
        member.setStatus(1);
        member.setTenantId(TenantContext.getTenantId());
        try {
            memberMapper.insert(member);
        } catch (DuplicateKeyException e) {
            // 并发注册同一手机号，唯一索引兜底
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "该手机号已注册，请直接登录");
        }
        member.setLastLoginAt(LocalDateTime.now());
        memberMapper.updateById(member);
        return issue(member, request.getGuestToken());
    }

    @Transactional(rollbackFor = Exception.class)
    public MemberLoginResponse login(MemberLoginRequest request, String clientIp) {
        TenantDirectory.TenantInfo tenant = tenantDirectory.requireEnabled(request.getTenantCode());
        return TenantContext.call(tenant.id(), () -> doLogin(request, clientIp));
    }

    private MemberLoginResponse doLogin(MemberLoginRequest request, String clientIp) {
        loginAttemptLimiter.checkAllowed(LOGIN_SCOPE, request.getPhone(), clientIp);
        Member member = findByPhone(request.getPhone());
        if (member == null
                || !passwordEncoder.matches(request.getPassword(), member.getPassword())
                || (member.getStatus() != null && member.getStatus() != 1)) {
            loginAttemptLimiter.onFailure(LOGIN_SCOPE, request.getPhone(), clientIp);
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "手机号或密码错误");
        }
        loginAttemptLimiter.onSuccess(LOGIN_SCOPE, request.getPhone(), clientIp);
        Member touch = new Member();
        touch.setId(member.getId());
        touch.setLastLoginAt(LocalDateTime.now());
        memberMapper.updateById(touch);
        return issue(member, request.getGuestToken());
    }

    @Transactional(rollbackFor = Exception.class)
    public void changePassword(Long memberId, String oldPassword, String newPassword) {
        Member member = memberMapper.selectById(memberId);
        if (member == null) {
            throw new BizException(ResultCode.UNAUTHORIZED.getCode(), "会员不存在");
        }
        if (!passwordEncoder.matches(oldPassword, member.getPassword())) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "原密码不正确");
        }
        Member update = new Member();
        update.setId(memberId);
        update.setPassword(passwordEncoder.encode(newPassword));
        memberMapper.updateById(update);
    }

    public Member findByPhone(String phone) {
        return memberMapper.selectOne(new LambdaQueryWrapper<Member>()
                .eq(Member::getPhone, phone)
                .eq(Member::getTenantId, TenantContext.getTenantId())
                .last("LIMIT 1"));
    }

    private MemberLoginResponse issue(Member member, String guestToken) {
        String token = jwtUtil.create(member.getId(), member.getPhone(), ROLE_MEMBER,
                TenantContext.getTenantId());
        MemberLoginResponse response = new MemberLoginResponse(
                token, jwtUtil.getExpireMinutes(), MemberInfo.of(member));
        Long guestUserId = resolveGuestUserId(guestToken);
        if (guestUserId != null) {
            GuestDataMergeService.MergeResult merged =
                    guestDataMergeService.mergeInto(guestUserId, member.getId());
            response.setMergedCartLines(merged.cartLines());
            response.setMergedOrders(merged.orders());
        }
        return response;
    }

    /**
     * 解析游客令牌并取出其 userId。
     *
     * <p>校验签名与角色，且要求 userId 为负数，杜绝伪造令牌窃取他人购物车/订单。
     *
     * @return 游客 userId；令牌缺失、无效或角色不符时返回 null
     */
    private Long resolveGuestUserId(String guestToken) {
        if (guestToken == null || guestToken.isBlank()) {
            return null;
        }
        try {
            Claims claims = jwtUtil.parse(guestToken);
            if (!ROLE_GUEST.equals(String.valueOf(claims.get("role")))) {
                return null;
            }
            long guestUserId = Long.parseLong(claims.getSubject());
            return guestUserId < 0 ? guestUserId : null;
        } catch (JwtException | NumberFormatException e) {
            return null;
        }
    }

    private String defaultNickname(String nickname, String phone) {
        if (nickname != null && !nickname.isBlank()) {
            return nickname.trim();
        }
        return "易宸会员" + phone.substring(phone.length() - 4);
    }
}
