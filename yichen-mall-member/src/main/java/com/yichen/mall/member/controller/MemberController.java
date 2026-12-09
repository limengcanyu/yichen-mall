package com.yichen.mall.member.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.member.dto.MemberInfo;
import com.yichen.mall.member.dto.MemberProfileRequest;
import com.yichen.mall.member.entity.Member;
import com.yichen.mall.member.mapper.MemberMapper;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 买家前台 · 会员资料（需会员令牌）。
 */
@RestController
@RequestMapping("/api/member")
public class MemberController {

    private final MemberMapper memberMapper;

    public MemberController(MemberMapper memberMapper) {
        this.memberMapper = memberMapper;
    }

    @GetMapping("/profile")
    public R<MemberInfo> profile() {
        return R.ok(MemberInfo.of(requireMember()));
    }

    @PutMapping("/profile")
    public R<MemberInfo> updateProfile(@Valid @RequestBody MemberProfileRequest request) {
        Member current = requireMember();
        Member update = new Member();
        update.setId(current.getId());
        if (request.getNickname() != null && !request.getNickname().isBlank()) {
            update.setNickname(request.getNickname().trim());
        }
        if (request.getAvatar() != null) {
            update.setAvatar(request.getAvatar());
        }
        if (request.getGender() != null) {
            update.setGender(request.getGender());
        }
        memberMapper.updateById(update);
        return R.ok(MemberInfo.of(memberMapper.selectById(current.getId())));
    }

    private Member requireMember() {
        Member member = memberMapper.selectById(LoginContext.getUserId());
        if (member == null) {
            throw new BizException(ResultCode.UNAUTHORIZED.getCode(), "会员不存在或已注销");
        }
        return member;
    }
}
