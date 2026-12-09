package com.yichen.mall.member.dto;

import com.yichen.mall.member.entity.Member;

/**
 * 会员信息（对外输出，不含密码）。
 */
public class MemberInfo {

    private Long id;

    /** 手机号脱敏：138****8000 */
    private String phone;

    private String nickname;

    private String avatar;

    private Integer gender;

    public static MemberInfo of(Member member) {
        MemberInfo info = new MemberInfo();
        info.id = member.getId();
        info.phone = maskPhone(member.getPhone());
        info.nickname = member.getNickname();
        info.avatar = member.getAvatar();
        info.gender = member.getGender();
        return info;
    }

    /** 11 位手机号保留前 3 后 4。 */
    static String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) {
            return phone;
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getNickname() {
        return nickname;
    }

    public void setNickname(String nickname) {
        this.nickname = nickname;
    }

    public String getAvatar() {
        return avatar;
    }

    public void setAvatar(String avatar) {
        this.avatar = avatar;
    }

    public Integer getGender() {
        return gender;
    }

    public void setGender(Integer gender) {
        this.gender = gender;
    }
}
