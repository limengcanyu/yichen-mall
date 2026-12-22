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
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 买家前台 · 会员资料（需会员令牌）。
 */
@Tag(name = "会员资料", description = "会员个人资料查询与修改，需 MEMBER 令牌")
@RestController
@RequestMapping("/api/member")
public class MemberController {

    private final MemberMapper memberMapper;

    public MemberController(MemberMapper memberMapper) {
        this.memberMapper = memberMapper;
    }

    @Operation(summary = "我的资料",
            description = "需 MEMBER 令牌。返回昵称、头像、手机号与注册时间；游客令牌访问报业务错误")
    @GetMapping("/profile")
    public R<MemberInfo> profile() {
        return R.ok(MemberInfo.of(requireMember()));
    }

    @Operation(summary = "修改我的资料",
            description = "需 MEMBER 令牌。昵称去首尾空白后非空才更新，头像传空串表示清空；返回更新后的资料")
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
